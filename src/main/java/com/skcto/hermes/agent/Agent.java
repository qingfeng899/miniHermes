package com.skcto.hermes.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.*;
import com.skcto.hermes.collector.TrajectoryCollector;
import com.skcto.hermes.compress.CompressionService;
import com.skcto.hermes.compress.ContextCompressor;
import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.constant.Constants;
import com.skcto.hermes.extract.KnowledgeExtractor;

import com.skcto.hermes.http.ModelClient;
import com.skcto.hermes.manager.MemoryManager;
import com.skcto.hermes.manager.SessionManager;
import com.skcto.hermes.manager.SkillManager;
import com.skcto.hermes.tool.ToolRegistry;
import org.slf4j.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

import static org.slf4j.LoggerFactory.getLogger;

/**
 * <h3>对话执行引擎（Agent）</h3>
 *
 * <p>把一条用户输入扩展为完整的多轮执行闭环：
 * user 消息入历史 → 请求模型 → 执行工具调用 → 回填 tool 结果 → 再次请求模型，
 * 直到得到最终 assistant 文本。</p>
 *
 * <h3>核心职责</h3>
 * <ul>
 *   <li>维护 {@code conversationHistory}，保证上下文连续性</li>
 *   <li>组织模型调用与工具分发，驱动”模型-工具-模型”循环</li>
 *   <li>将已注册工具转换为 LLM 可识别的函数定义列表</li>
 *   <li>会话结束时触发轨迹收集与知识提取（自进化）</li>
 * </ul>
 *
 * <h3>初始化流程</h3>
 * <p>{@link ToolRegistry} 是饿汉式单例，类加载时私有构造器自动完成
 * {@code FileTool} 和 {@code MemoryTool} 的注册。Agent 构造时只需
 * {@code getInstance()} 获取已初始化的注册表，直接构建 {@code toolsDefinition} 即可，
 * 无需手动调用任何初始化方法。</p>
 *
 * <h3>协议约束</h3>
 * <p>当模型返回 {@code tool_calls} 时，必须先将 assistant 消息写入历史，
 * 再追加 {@code role=tool} 的结果消息。顺序错误会导致 400 错误：
 * “Messages with role 'tool' must be a response ...”</p>
 *
 * @see ModelClient
 * @see ToolRegistry
 * @see ModelMessage
 */
public class Agent {
    private static final Logger logger = getLogger(Agent.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    // ╔══════════════════════════════════════════════════╗
    // ║  UI 样式层 — 终端 ANSI 颜色常量                ║
    // ╚══════════════════════════════════════════════════╝
    private static final String R = "\033[0m";       // 重置所有样式
    private static final String B = "\033[1m";        // 粗体
    private static final String CYAN = "\033[36m";    // 青色（AI 名称）
    private static final String YELLOW = "\033[33m";  // 黄色（提示关键词）
    private static final String GRAY = "\033[90m";    // 灰色（辅助信息）
    // ═══════════════════ UI 样式层结束 ═══════════════════

    // ═══════════════════ 业务字段 ═══════════════════
    private final HermesConfig config;
    private final ModelClient modelClient;

    /** 工具注册表（饿汉式单例，类加载时已自动注册 FileTool + MemoryTool） */
    private final ToolRegistry toolRegistry = ToolRegistry.getInstance();
    /** 缓存的工具定义列表，构造时构建一次，后续请求复用 */
    private final List<Map<String, Object>> toolDefinitions;

    private String sessionId;

    /** 对话历史，模型协议层的消息序列 */
    private int maxToolRounds = 10;
    private final List<ModelMessage> conversationHistory = new ArrayList<>();

    private final MemoryManager memoryManager = new MemoryManager();

    private TrajectoryCollector trajectoryCollector;
    private KnowledgeExtractor knowledgeExtractor;
    private final SessionManager sessionManager = new SessionManager(Constants.getHermesHome().resolve("memory"));

    // Context compression
    private ContextCompressor contextCompressor;
    private CompressionService compressionService;
    private static final int COMPRESSION_THRESHOLD = 4000;

    /** 当前平台标识，影响 system prompt 中的平台提示 */
    private String platform = "cli";

    /**
     * 构造 Agent 实例。
     *
     * <p>{@link ToolRegistry} 在类加载时已完成工具注册，此处直接构建工具定义，
     * 再初始化学习组件（轨迹收集、知识提取）。</p>
     */
    public Agent(HermesConfig config) {
        this.config = config;
        this.modelClient = new ModelClient(config);
        this.toolDefinitions = buildToolsDefinition();
        this.maxToolRounds = config.getMaxTurns();

        this.contextCompressor = new ContextCompressor(config.getMaxTokens());
        this.compressionService = new CompressionService(config);

        this.sessionId = "cli"
                + Long.toString(System.currentTimeMillis(), 36)
                + Long.toString(ThreadLocalRandom.current().nextLong(36 * 36), 36);

        initializeLearningComponent();
    }

    /** 设置当前平台标识，影响 system prompt 中的平台提示 */
    public void setPlatform(String platform) {
        this.platform = platform;
    }

    /** 设置自定义 sessionId（用于飞书等多平台场景，每个用户独立会话） */
    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }



    // ╔══════════════════════════════════════════════════╗
    // ║  UI 样式层 — 终端输出格式方法                         ║
    // ╚══════════════════════════════════════════════════╝

    /** 启动时的欢迎横幅 */
    private void printBanner() {
        String line = GRAY + "  " + "─".repeat(44) + R;
        System.out.println();
        System.out.println(line);
        System.out.println("  " + B + CYAN + "Hermes" + R + GRAY + " · AI 对话引擎" + R);
        System.out.println(GRAY + "  模型: " + config.getCurrentModel()
                + "  |  输入 " + YELLOW + "exit" + GRAY + " 退出" + R);
        System.out.println(line);
    }

    // ═══════════════════ 业务逻辑层 ═══════════════════

    /**
     * 将已注册工具转为 OpenAI function calling 格式的工具定义列表。
     *
     * <p>在 Agent 构造时调用一次，结果缓存到 {@link #toolDefinitions}。
     * <pre>{@code
     * [
     *   {
     *     "type": "function",
     *     "function": {
     *       "name": "工具名",
     *       "description": "工具用途说明",
     *       "parameters": { JSON Schema 参数定义 }
     *     }
     *   }
     * ]
     * }</pre>
     */
    private List<Map<String, Object>> buildToolsDefinition() {
        Set<String> allToolNames = new HashSet<>(toolRegistry.getAllToolNames());
        return toolRegistry.getDefinitions(allToolNames);
    }

    public void run() {
        printBanner();

        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
        conversationHistory.add(ModelMessage.system(buildSystemPrompt()));

        boolean completed = true;
        while (true) {
            try {
                System.out.print("\n" + GRAY + "▸ " + R);        // UI: 灰色提示符
                String input = reader.readLine();

                if (input == null) {
                    continue;
                }

                if (input.equalsIgnoreCase("exit")) {
                    System.out.println(GRAY + "  会话结束，正在保存..." + R);  // UI
                    break;
                }

                String reply = processUserMessage(input);
                if (reply == null) {
                    completed = false;
                    break;
                }
                System.out.println("\n" + B + CYAN + "  ◈ Hermes" + R + "\n" + GRAY + "  " + "-".repeat(40) + R);
                System.out.println("  " + reply.replace("\n", "\n  "));

            } catch (IOException e) {
                logger.error("Error reading input or communicating with model: ", e);
                completed = false;
                break;
            }
        }

        endSession(completed);
        System.out.println(GRAY + "\n  再见~" + R);  // UI

    }

    /**
     * 处理单条用户输入，驱动"模型-工具-模型"闭环直到获得最终回复。
     *
     * <p>此方法不执行任何 I/O，只返回最终回复文本。展示方式由调用方决定。</p>
     *
     * @param input 用户输入文本
     * @return 最终回复文本，超时/异常返回 null
     */
    public String processUserMessage(String input) {
        // 确保对话历史以 system prompt 开头（飞书等非 CLI 场景自动注入）
        if (conversationHistory.isEmpty() || !"system".equals(conversationHistory.get(0).getRole())) {
            conversationHistory.add(0, ModelMessage.system(buildSystemPrompt()));
        }

        conversationHistory.add(ModelMessage.user(input));

        int round = 0;
        while (round < maxToolRounds) {
            round++;
            try {
                applyContextCompression();
                ChatCompletionResponse response = modelClient.chatCompletion(conversationHistory, toolDefinitions, false);

                ModelMessage assistentMessage = response.getMessage();
                if (assistentMessage == null) {
                    break;
                }
                conversationHistory.add(assistentMessage);
                if (response.hasToolCalls()) {
                    List<ToolCall> toolCalls = assistentMessage.getToolCalls();
                    for (ToolCall toolCall : toolCalls) {
                        String result = executeToolCall(toolCall);
                        conversationHistory.add(ModelMessage.tool(result, toolCall.getId()));
                    }
                } else {
                    persistSession();
                    return assistentMessage.getContent();
                }

            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        logger.warn("工具调用已达最大轮次 {}，强制终止当前对话", maxToolRounds);
        persistSession();
        return null;
    }




    /**
     * 解析工具调用参数并分发到 {@link ToolRegistry#dispatch} 执行。
     *
     * @param toolCall LLM 返回的工具调用（含 function.name + arguments JSON）
     * @return 工具执行结果 JSON 字符串
     */
    private String executeToolCall(ToolCall toolCall) throws JsonProcessingException {
        Function function = toolCall.getFunction();
        String arguments = function.getArguments();

        Map<String, Object> args = mapper.readValue(arguments, Map.class);
        return toolRegistry.dispatch(function.getName(), args);
    }

    /**
     * 初始化自进化组件：轨迹收集器和知识提取器。
     *
     * <p>在构造器末尾调用，若初始化失败不影响对话功能。</p>
     */
    private void initializeLearningComponent() {
        this.trajectoryCollector = new TrajectoryCollector();
        this.knowledgeExtractor = new KnowledgeExtractor(memoryManager,config);

        trajectoryCollector.startSession(sessionId,config.getCurrentModel());
    }

    /**
     * 将当前对话历史写入磁盘，防止数据丢失。
     *
     * <p>每轮对话结束后调用，遍历 {@link #conversationHistory} 提取消息
     * 写入 {@link Session}，通过 {@link SessionManager} 持久化。</p>
     */
    private void persistSession(){
        Session session = sessionManager.getSession(sessionId);

        //写入前先清空session，防止重复
        session.messages.clear();
        for (ModelMessage modelMessage : conversationHistory) {
            if (modelMessage.getRole()!=null && modelMessage.getContent()!=null) {
                session.addMessage(modelMessage.getRole(),modelMessage.getContent());
            }
        }
        sessionManager.saveSession(session);

    }

    /**
     * 结束当前会话，触发轨迹收集与知识提取。
     *
     * <p>将对话历史写入 {@link TrajectoryCollector}，若正常结束（非异常退出）
     * 则调用 {@link KnowledgeExtractor#onSessionEnd} 提取洞察和记忆。</p>
     *
     * @param completed true 表示正常结束，触发知识提取；false 表示异常退出
     */
    private void endSession(boolean completed){
        //数据收集
        for (ModelMessage modelMessage : conversationHistory) {
            trajectoryCollector.addMessage(sessionId,modelMessage);
        }
        trajectoryCollector.endSession(sessionId,completed);

        if (completed){
            ExtractionResult extractionResult = knowledgeExtractor.onSessionEnd(sessionId, conversationHistory);
            if (!extractionResult.getInsights().isEmpty()){
                logger.info("知识提取（洞察的内容）: {}", extractionResult.getInsights());
            }
            if (!extractionResult.getMemoriesSaved().isEmpty()){
                logger.info("保存的记忆: {}", extractionResult.getMemoriesSaved());
            }
            if(extractionResult.hasSkillCandidate()){
                String skillCandidate = extractionResult.getSkillCandidate();
                logger.info("技能候选: {}", skillCandidate);
//                processUserMessage("利用tool帮我根据这个内容创建skill"+ skillCandidate);
                skillPersisting(skillCandidate);
            }

        }

        persistSession();
        trajectoryCollector.shutdown();
    }

    /**
     * 持久化技能
     * <p>一次性驱动<b>"模型-工具-模型"</b></p>
     * <p>如果直接使用{@link #processUserMessage(String)}处理，执行驱动"模型-工具-模型"，
     * 模型会产生一些不必要的调用，如验证sill是否成功创建，浪费token
     *
     * </p>
     * @param skillCandidate 技能候选
     */
    @Deprecated
    private void skillPersisting(String skillCandidate) {
        String skillPrompt = "利用tool帮我根据这个内容创建skill"+ skillCandidate;
        ModelMessage modelMessage = new ModelMessage();
        modelMessage.setContent(skillPrompt);
        modelMessage.setRole("user");
        List<ModelMessage> list = new ArrayList<>();
        list.add(ModelMessage.system(buildSystemPrompt()));
        list.add(modelMessage);
        try {
            ChatCompletionResponse response = modelClient.chatCompletion(list, this.toolDefinitions, false);
            ModelMessage assistantMessage = response.getMessage();
            // Execute tool calls
            List<ToolCall> toolCalls = assistantMessage.getToolCalls();
            for (ToolCall toolCall : toolCalls) {
                executeToolCall(toolCall);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }


    /**
     * 构建系统提示词
     */
    private String buildSystemPrompt() {
        StringBuilder prompt = new StringBuilder();

        // 智能体提示词
        prompt.append(Constants.DEFAULT_AGENT_IDENTITY).append("\n\n");

        // 记忆提示词
        prompt.append(Constants.MEMORY_GUIDANCE).append("\n\n");

        // 工具强制使用提示词
        prompt.append(Constants.TOOL_USE_ENFORCEMENT_GUIDANCE).append("\n\n");

        // 执行规范
       // prompt.append(Constants.EXECUTION_DISCIPLINE_GUIDANCE).append("\n\n");

        // 会话回忆
        prompt.append(Constants.SESSION_SEARCH_GUIDANCE).append("\n\n");

        // Skills
        prompt.append(Constants.SKILLS_GUIDANCE).append("\n\n");

        // 平台提示
        String platformHint = Constants.PLATFORM_HINTS.getOrDefault(platform, "");
        if (!platformHint.isEmpty()) {
            prompt.append(platformHint).append("\n\n");
        }

        // 记忆上下文
        String memoryContext = memoryManager.getSystemPromptSnapshot();
        if (!memoryContext.isEmpty()) {
            prompt.append(memoryContext).append("\n\n");
        }

//        // 可用工具列表
//        prompt.append("## Available Tools\n\n");
//        for (Map<String, Object> tool : toolDefinitions) {
//            Map<String, Object> function = (Map<String, Object>) tool.get("function");
//            if (function != null) {
//                prompt.append("- ").append(function.get("name"));
//                if (function.containsKey("description")) {
//                    String desc = (String) function.get("description");
//                    // 修剪长描述
//                    if (desc.length() > 200) {
//                        desc = desc.substring(0, 200) + "...";
//                    }
//                    prompt.append(": ").append(desc);
//                }
//                prompt.append("\n");
//            }
//        }

        // 添加可用技能 开关
//        prompt.append("\n").append(buildSkillsPrompt());

        return prompt.toString();
    }

    /**
     * 构建已安装技能的 prompt 片段，在 Agent 启动时注入 system prompt。
     * <p>利用{@link SkillManager#listSkills()}返回反序列化的{@link Skill}列表</p>
     * <p>加载所有可用技能的名称、描述和标签，让 LLM 从对话一开始就知道
     * 有哪些技能可用，无需先调用 {@code skill_list} 探查。</p>
     *
     * @return 格式化的技能列表 Markdown；无技能时返回空字符串
     */
    private String buildSkillsPrompt() {
        SkillManager skillManager = new SkillManager();
        List<Skill> skills = skillManager.listSkills();

        if (skills.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("## 已安装技能\n\n");
        sb.append("以下是当前可用的技能，你可以通过 skill_get 查看完整内容，通过 skill_search 按关键词搜索：\n\n");

        for (Skill skill : skills) {
            //skill名字
            sb.append("- **").append(skill.getName()).append("**");
            //skill描述
            if (skill.getDescription() != null && !skill.getDescription().isEmpty()) {
                sb.append(": ").append(skill.getDescription());
            }
            //skill标签
            if (skill.getTags() != null && !skill.getTags().isEmpty()) {
                sb.append("  [标签: ").append(String.join(", ", skill.getTags())).append("]");
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    /**
     * 压缩上下文方法（第一层）
     * <p>自动判断是否需要压缩</p>
     * <p>上游{@link #processUserMessage(String)}调用</p>
     *
     */
    private void applyContextCompression(){
        //估算token
        int estimatedTokens = contextCompressor.estimateTokens(conversationHistory);

        // Level 1: 检查是否需要本地压缩
        if (estimatedTokens > contextCompressor.getTargetTokens()){
            logger.info("第一层压缩……");
            List<ModelMessage> compressed = contextCompressor.compress(conversationHistory);

            if (compressed.isEmpty()) {
                logger.error("第一层压缩返回空列表，保留原始历史");
                return;
            }

            // 应用压缩后的内容
            conversationHistory.clear();
            conversationHistory.addAll(compressed);

            //估算压缩后的tokens
            int compressedTokens = contextCompressor.estimateTokens(compressed);
            logger.debug("压缩后的tokens: {},达到level2需要400", compressedTokens);

            //判断是否需要Level 2:压缩
            if(compressedTokens > COMPRESSION_THRESHOLD){
                applyLLMBasedCompression();
            }
        }
    }

    /**
     * 压缩上下文方法（第二层）
     */
    private void applyLLMBasedCompression() {
        logger.info("第二层压缩……");

        try {
            // 保存系统消息
            List<ModelMessage> systemMessages = new ArrayList<>();
            for (ModelMessage msg : conversationHistory) {
                if ("system".equals(msg.getRole())) {
                    systemMessages.add(msg);
                }
            }

            // 格式化聊天数据
            StringBuilder conversationText = new StringBuilder();
            for (ModelMessage msg : conversationHistory) {
                if (msg.getRole() != null && msg.getContent() != null) {
                    conversationText.append(msg.getRole()).append(": ")
                            .append(msg.getContent()).append("\n\n");
                }
            }


            String compressedText = compressionService.compress(conversationText.toString());


            ModelMessage userQuestion = null;
            for (int i = conversationHistory.size() - 1; i >= 0; i--) {
                if ("user".equalsIgnoreCase(conversationHistory.get(i).getRole())) {
                    userQuestion = conversationHistory.get(i);
                    break;
                }
            }

            // 应用压缩后的数据
            conversationHistory.clear();
            conversationHistory.addAll(systemMessages);
            // 添加压缩总结
            conversationHistory.add(ModelMessage.assistant(
                    "[Compressed Conversation History]\n" + compressedText));

            //兜底用户消息
            boolean hasUser = conversationHistory.stream()
                    .anyMatch(m -> "user".equalsIgnoreCase(m.getRole()));
            if (!hasUser) {
                conversationHistory.add(userQuestion);
            }

            int finalTokens = contextCompressor.estimateTokens(conversationHistory);
        } catch (Exception e) {
            logger.error("LLM压缩失败", e);
            throw new RuntimeException(e);
        }

    }
}
