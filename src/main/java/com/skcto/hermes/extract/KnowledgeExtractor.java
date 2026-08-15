package com.skcto.hermes.extract;

import com.skcto.hermes.bean.ExtractionResult;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.http.ModelClient;
import com.skcto.hermes.manager.MemoryManager;
import com.skcto.hermes.manager.LearningCandidateManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 知识提取器。
 *
 * <p>负责在会话结束后对对话内容进行二次分析，主要做三件事：</p>
 * <ol>
 *     <li>提取可复用的洞察信息，结果见 {@link ExtractionResult#getInsights()}</li>
 *     <li>判断哪些洞察值得进入长期记忆审核队列，但不直接写入生效记忆</li>
 *     <li>尝试从对话中归纳可复用技能，并登记为待审核候选</li>
 * </ol>
 *
 * <p>这个类的核心目标不是“直接回答用户”，而是提出可审计的学习建议。所有自动结果
 * 都先进入 {@link LearningCandidateManager} 管理的 {@code PENDING} 队列，不会直接进入
 * system prompt，也不会自动创建 Skill。</p>
 */
public class KnowledgeExtractor {
    /** 日志对象，用于记录提取过程中的异常和关键信息。 */
    private static final Logger logger = LoggerFactory.getLogger(KnowledgeExtractor.class);
    /**
     * 记忆关键词词库。
     *
     * <p>只要洞察文本中命中这些词中的任意一个，就认为它更适合保存到长期记忆。</p>
     */
    private static final List<String> MEMORY_KEYWORDS = List.of(
            "key",
            "important",
            "user",
            "preference",
            "decision",
            "config",
            "workflow",
            "pattern",
            "note",
            "memory",
            "remember",
            "project",
            "重要",
            "环境",
            "偏好",
            "注意"
    );

    /** 用于向大模型发起提取请求的客户端，*/
    private final ModelClient modelClient;
    /** 负责候选去重、证据记录和 PENDING 状态持久化，不提供自动批准入口。 */
    private final LearningCandidateManager candidateManager;

    /** 是否启用会话结束后的自动提取。 */
    private final boolean autoExtractEnabled = true;
    /** 单次会话最多保留多少条洞察。 */
    private final int maxInsightsPerSession = 5;
    /** 触发提取所需的最小消息数，避免空对话也去调用模型。 */
    private final int minMessagesForExtraction = 2;

    /**
     * 创建知识提取器。
     *
     * @param memoryManager 为兼容旧构造调用保留；自动提取不再直接写入正式记忆
     * @param hermesConfig 运行配置
     */
    public KnowledgeExtractor(MemoryManager memoryManager, HermesConfig hermesConfig) {
        this.modelClient = new ModelClient(hermesConfig);
        this.candidateManager = new LearningCandidateManager();
    }


    /**
     * <b>会话结束时提取知识</b>。
     *
     * <p>这是对外暴露的主入口，在 Agent 结束一轮对话后调用。
     * 整个提取流程分三步：</p>
     * <ol>
     *     <li>调用 {@link #extractInsights(List)} 让模型从对话中提炼洞察</li>
     *     <li>粗筛洞察，并登记带来源证据的 {@code MEMORY/PENDING} 候选</li>
     *     <li>调用 {@link #extractSkillPattern(List)} 归纳流程，并登记 {@code SKILL/PENDING} 候选</li>
     * </ol>
     *
     * <p>前置条件：自动提取已开启（{@link #autoExtractEnabled}），
     * 且对话消息数至少达到 {@link #minMessagesForExtraction}，否则直接返回空结果。</p>
     *
     * @param sessionId 会话唯一标识
     * @param messages  当前会话的全部消息（{@link ModelMessage} 列表）
     * @return 提取结果，包含洞察、技能候选预览和已登记的候选 ID
     */
    public ExtractionResult onSessionEnd(String sessionId ,List<ModelMessage> messages) {
        // 前置检查：自动提取关闭或消息数不足时，直接返回空结果
        if (!autoExtractEnabled) {
            return ExtractionResult.empty();
        }

        int userCount = 0;
        for (ModelMessage message : messages) {
            if ("user".equals(message.getRole())) {
                userCount++;
            }
        }
        if (userCount < minMessagesForExtraction){
            return  ExtractionResult.empty();
        }

        ExtractionResult result = new ExtractionResult();

        // 第一步：调用模型从对话中提取洞察
        List<String> insights = extractInsights(messages);
        result.setInsights(insights);

        List<String> evidenceMessageIds = messages.stream()
                .filter(message -> message != null && message.getMessageId() != null)
                .map(ModelMessage::getMessageId)
                .toList();

        // 第二步：只登记候选，不自动改变长期记忆
        for (String insight : insights) {
            if (shouldSaveToMemory(insight)) {
                try {
                    String candidateId = candidateManager.stage("MEMORY", insight, sessionId, evidenceMessageIds);
                    result.addLearningCandidateId(candidateId);
                } catch (Exception e) {
                    logger.warn("登记记忆候选失败，不影响主会话: {}", e.getMessage());
                }
            }
        }

        // 第三步：尝试从对话中归纳可复用的技能模式
        Optional<String> skill = extractSkillPattern(messages);
        skill.ifPresent(candidate -> {
            result.setSkillCandidate(candidate);
            try {
                result.addLearningCandidateId(candidateManager.stage(
                        "SKILL", candidate, sessionId, evidenceMessageIds));
            } catch (Exception e) {
                logger.warn("登记技能候选失败，不影响主会话: {}", e.getMessage());
            }
        });

        return result;
    }

    /**
     * <b>提取技能模式</b>。
     *
     * <p>这里的”技能”指的是能被抽象成固定流程、可重复执行的工作模式，
     * 例如”用户要求生成单元测试时的标准步骤”或”调试特定类型错误的排查套路”。</p>
     *
     * <p>技能提取有较高的门槛要求，需要先通过 {@link #isSkillWorthyWorkFlow(List)}
     * 判断当前对话是否具备”技能抽象价值”——通常要求对话中有多次工具调用、
     * 足够的用户交互轮次，避免对短对话做无意义的模式归纳。</p>
     *
     * <p>通过门槛后，会构建专门的技能提取提示词
     * （参见 {@link #buildSkillExtractionPrompt(String)}），
     * 交给模型生成结构化的技能文档。提取结果会回填到
     * {@link ExtractionResult#setSkillCandidate(String)}。</p>
     *
     * @param messages 对话消息
     * @return 技能候选文本，不满足条件时返回空
     */
    private Optional<String> extractSkillPattern(List<ModelMessage> messages) {
        // 前置判断：工具调用数 / 用户消息数 / 总消息数是否达到技能提取门槛
        if (!isSkillWorthyWorkFlow(messages)){
            return Optional.empty();
        }
        String formatConversation = formatConversation(messages);
        //构建技能提取提示词
        String prompt = buildSkillExtractionPrompt(formatConversation);
        String response = callExtractionModel(prompt);
        return Optional.ofNullable(response)
                .map(String::trim)
                .filter(value -> value.length() > 100);


    }

    /**
     * 检测技能模式（工具调用≥3, 用户消息≥2, 总消息≥6）
     * @param messages
     * @return
     */
    private boolean isSkillWorthyWorkFlow(List<ModelMessage> messages) {
        // 检查对话是否呈现出可复用模式
        int toolCalls = 0;
        int userMessages = 0;

        //统计
        for (ModelMessage msg : messages) {
            if ("user".equals(msg.getRole())) userMessages++;
            if (msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
                toolCalls += msg.getToolCalls().size();
            }
        }
        return  toolCalls >= 3 && userMessages >= 2 && messages.size() >= 6;
    }

    /**
     * <b>判断一条洞察是否值得写入长期记忆</b>。
     *
     * <p>采用”粗过滤 + 关键词命中”的两层策略：</p>
     * <ol>
     *     <li>粗过滤：长度不足 30 字符的直接丢弃；包含 “summary” 或 “overview”
     *         的内容通常是总结性描述，不适合沉淀为长期记忆</li>
     *     <li>关键词命中：剩余内容转为小写后，与 {@link #MEMORY_KEYWORDS} 词库
     *         逐一比对，命中任意关键词即认为有记忆价值</li>
     * </ol>
     *
     * <p>命中的洞察只生成待审核候选，不会直接写入正式长期记忆。</p>
     *
     * @param insight 洞察文本
     * @return {@code true} 表示应该保存到长期记忆
     */
    private boolean shouldSaveToMemory(String insight) {
        // 粗过滤：太短的内容信息量不足，直接丢弃
        if (insight.length() <30)return false;

        String lowerCase = insight.toLowerCase();
        // 粗过滤：总结性描述不适合沉淀为记忆
        if(lowerCase.contains("summary") || lowerCase.contains("overview")) {
            return false;
        }

        // 关键词命中：遍历词库，命中任意一个即视为有记忆价值
        for (String keyWord : MEMORY_KEYWORDS){
            if (lowerCase.contains(keyWord)) {
                return true;
            }
        }
        return false;
    }


    /**
     * <b>从对话中提取洞察信息</b>。
     *
     * <p>提取流程分三步：</p>
     * <ol>
     *     <li>调用 {@link #formatConversation(List)} 将消息列表拼成纯文本对话</li>
     *     <li>调用 {@link #callExtractionModel(String)} 让模型分析并返回洞察</li>
     *     <li>调用 {@link #parseInsights(String)} 解析模型输出为结构化列表</li>
     * </ol>
     *
     * <p>调用模型失败时会捕获异常并返回空列表，不中断上游流程。</p>
     *
     * @param messages 对话消息列表
     * @return 洞察文本列表，最多 {@link #maxInsightsPerSession} 条
     */
    private List<String> extractInsights(List<ModelMessage> messages) {
        // 把结构化消息拼成模型更容易理解的纯文本对话
        String conversation = formatConversation(messages);
        // 构建提取提示词，交给模型分析
        String prompt = buildInsightExtractionPrompt(conversation);
        try {
            // 调用模型获取原始输出
            String response = callExtractionModel(prompt);
            // 解析模型输出为结构化洞察列表
            return parseInsights(response);
        } catch (Exception e) {
            logger.error("extracting insights时出错", e);
            return new ArrayList<>();
        }
    }


    /**
     * <b>格式化对话消息为纯文本</b>。
     *
     * <p>将 {@link ModelMessage} 列表转换成模型更容易理解的对话文本格式：
     * 每行以角色名（大写）开头，后跟消息内容，消息之间用空行分隔。</p>
     *
     * <p>输出示例：</p>
     * <pre>{@code
     * USER: 帮我写一个排序函数
     *
     * ASSISTANT: 好的，这是快速排序的实现...
     *
     * USER: 能否加上注释？
     * }</pre>
     *
     * <p>只处理有文本内容的消息，跳过纯 tool_call 等无 content 的消息。</p>
     *
     * @param messages 对话消息列表
     * @return 格式化后的对话文本
     */
    private String formatConversation(List<ModelMessage> messages) {
        StringBuilder sb = new StringBuilder();
        for (ModelMessage msg : messages) {
            // 只处理有实际文本内容的消息，跳过 tool_call 等空 content 消息
            if (msg.getContent() != null && !msg.getContent().isEmpty()) {
                sb.append(msg.getRole().toUpperCase())
                        .append(": ")
                        .append(msg.getContent())
                        .append("\n\n");
            }
        }
        return sb.toString();
    }

    /**
     * <b>构建技能提取提示词</b>。
     *
     * <p>使用文本块（text block）模板，引导模型从对话中归纳出结构化的技能文档。
     * 要求模型输出包含四个方面：适用场景、步骤说明、常见陷阱、示例用法。
     * 对话内容通过 {@code %s} 占位符注入模板。</p>
     *
     * <p>调用方：{@link #extractSkillPattern(List)}，在通过技能门槛检查后使用。</p>
     *
     * @param conversation 格式化后的对话文本
     * @return 技能提取提示词
     */
    private String buildSkillExtractionPrompt(String conversation) {
        return """
            This conversation demonstrates a successful workflow.
            Create a skill documentation that captures this pattern.

            Include:
            - When to use this approach
            - Step-by-step instructions
            - Common pitfalls or variations
            - Example usage

            Format as code documentation.

            Conversation demonstrating the workflow:
            %s

            Skill documentation:
            """.formatted(conversation);
    }


    // ======================== 模型调用 ========================

    /**
     * <b>调用提取模型</b>。
     *
     * <p>把 prompt 当作一次用户输入发送给模型，让模型直接返回提取结果。
     * 底层委托给 {@link ModelClient#callExtractionModel(String, int, double)}，
     * 使用较低的 temperature（{@code 0.3}）以获得更稳定、可预测的提取输出，
     * 最大输出 token 数设为 {@code 2000}。</p>
     *
     * <p>较低的 temperature 适合知识提取场景，因为它需要的是"准确归纳"而非"创造性发散"。</p>
     *
     * @param prompt 构建好的提取提示词
     * @return 模型原始输出文本
     * @throws Exception 网络异常或模型调用失败时抛出
     */
    private String callExtractionModel(String prompt) {
        return modelClient.callExtractionModel(prompt, 2000, 0.3);
    }


    /**
     * <b>解析模型输出的洞察文本</b>。
     *
     * <p>模型通常以编号列表（{@code 1. xxx}）或项目符号（{@code - xxx}、{@code * xxx}）
     * 的格式返回洞察，本方法按行解析并清洗：</p>
     * <ol>
     *     <li>按换行符拆分原始输出</li>
     *     <li>去除行首的编号（如 {@code 1. }）或项目符号（{@code - }、{@code * }）</li>
     *     <li>过滤掉太短（≤20 字符，信息量不足）或太长（≥500 字符，可能是格式错误）的条目</li>
     *     <li>截取前 {@link #maxInsightsPerSession} 条，防止洞察数量过多</li>
     * </ol>
     *
     * @param response 模型原始输出
     * @return 清洗后的洞察文本列表
     */
    private List<String> parseInsights(String response) {
        List<String> insights = new ArrayList<>();

        // 空响应直接返回空列表
        if (response == null || response.trim().isEmpty()) {
            return insights;
        }

        // 按行解析：去除编号和项目符号，过滤无效行
        for (String line : response.split("\\n")) {
            line = line.trim();
            // 去除编号（1. 2. 3.）或项目符号（- *）
            line = line.replaceFirst("^\\d+\\.\\s*", "")
                    .replaceFirst("^[-*]\\s*", "");
            // 长度过滤：太短无信息量，太长可能是格式异常
            if (line.length() > 20 && line.length() < 500) {
                insights.add(line);
            }
        }

        // 截取上限，防止洞察数量过多
        return insights.stream()
                .limit(maxInsightsPerSession)
                .collect(java.util.stream.Collectors.toList());
    }


    /**
     * <b>构建洞察提取提示词</b>。
     *
     * <p>使用文本块（text block）模板，引导模型从对话中提取 3-5 条值得记住的关键事实。
     * 提示词明确要求模型关注五个维度：用户偏好/需求、重要决策、配置细节、
     * 项目特定信息、可复用的模式或工作流。要求输出为编号列表，具体且可操作。</p>
     *
     * <p>该提示词最终通过 {@link #callExtractionModel(String)} 发送给模型。
     * 对话内容通过 {@code %s} 占位符注入模板。</p>
     *
     * @param conversation 格式化后的对话文本
     * @return 洞察提取提示词
     */
    private String buildInsightExtractionPrompt(String conversation) {
        return """
            Analyze this conversation and extract 3-5 key facts or insights that should be remembered.

            Focus on:
            - User preferences or requirements
            - Important decisions made
            - Configuration details
            - Project-specific information
            - Patterns or workflows that might be reused

            Format as a numbered list. Be specific and actionable.

            Conversation:
            %s

            Key insights to remember:
            """.formatted(conversation);
    }

}
