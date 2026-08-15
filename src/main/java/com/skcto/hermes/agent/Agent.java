package com.skcto.hermes.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.*;
import com.skcto.hermes.collector.TrajectoryCollector;
import com.skcto.hermes.compress.ContextAssemblyResult;
import com.skcto.hermes.compress.ContextManager;
import com.skcto.hermes.compress.ContextWindowExceededException;
import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.constant.Constants;
import com.skcto.hermes.extract.KnowledgeExtractor;

import com.skcto.hermes.http.ModelClient;
import com.skcto.hermes.manager.MemoryManager;
import com.skcto.hermes.manager.SessionManager;
import com.skcto.hermes.manager.SessionOpenMode;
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
 *   <li>按完整 turn 边界提交或回滚会话，避免恢复到半条工具协议链</li>
 *   <li>通过 {@link ContextManager} 构造非破坏性的有限上下文视图</li>
 *   <li>会话结束时触发轨迹收集，并只登记待审核学习候选</li>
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

    /** 工具注册表（饿汉式单例，类加载时完成内置工具注册） */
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
    /** 严格 Session 生命周期和 SQLite 持久化门面。 */
    private final SessionManager sessionManager;
    /** 当前 Agent 绑定的可恢复 Session 聚合。 */
    private Session currentSession;
    /** 最近一次完整提交的 transcript，用于失败时丢弃未完成 turn。 */
    private final List<ModelMessage> lastCommittedHistory = new ArrayList<>();

    /** 只压缩模型请求视图、不删除权威 transcript 的上下文管理器。 */
    private final ContextManager contextManager;

    /** 当前平台标识，影响 system prompt 中的平台提示 */
    private String platform = "cli";

    /**
     * 构造 Agent 实例。
     *
     * <p>默认生成新的 Session ID，并按 {@link SessionOpenMode#NEW} 打开会话；随后恢复
     * 运行状态、构建工具定义并初始化轨迹收集和候选提取组件。</p>
     *
     * @param config Agent、模型和上下文管理配置
     */
    public Agent(HermesConfig config) {
        this(config, new SessionManager(Constants.getHermesHome()), generateSessionId(), SessionOpenMode.NEW);
    }

    private Agent(
            HermesConfig config,
            SessionManager sessionManager,
            String sessionId,
            SessionOpenMode openMode) {
        this.config = config;
        this.modelClient = new ModelClient(config);
        this.toolDefinitions = buildToolsDefinition();
        this.maxToolRounds = config.getMaxTurns();
        this.sessionManager = Objects.requireNonNull(sessionManager, "sessionManager");
        this.contextManager = new ContextManager(config);
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.currentSession = sessionManager.openSession(sessionId, openMode);
        restoreSessionState(currentSession, openMode);
        initializeLearningComponent();
    }

    /**
     * 使用自动生成的 ID 创建新的 CLI 会话。
     *
     * @param config Agent 运行配置
     * @return 已绑定新 Session 的 Agent
     */
    public static Agent startNew(HermesConfig config) {
        return new Agent(config);
    }

    /**
     * 严格恢复一个已经持久化的会话。
     *
     * @param config Agent 运行配置
     * @param sessionId 已存在的 Session ID
     * @return 恢复 transcript 和有效 checkpoint 后的 Agent
     * @throws com.skcto.hermes.manager.SessionOpenException Session 不存在或不可读取
     */
    public static Agent resume(HermesConfig config, String sessionId) {
        return new Agent(
                config,
                new SessionManager(Constants.getHermesHome()),
                sessionId,
                SessionOpenMode.RESUME);
    }

    /**
     * 使用显式会话管理器和 ID 创建新会话，主要用于嵌入式入口和测试。
     *
     * @param config Agent 运行配置
     * @param sessionManager 会话管理门面
     * @param sessionId 新 Session ID
     * @return 已绑定新 Session 的 Agent
     */
    public static Agent startNew(HermesConfig config, SessionManager sessionManager, String sessionId) {
        return new Agent(config, sessionManager, sessionId, SessionOpenMode.NEW);
    }

    /**
     * 使用显式会话管理器严格恢复会话，主要用于嵌入式入口和测试。
     *
     * @param config Agent 运行配置
     * @param sessionManager 会话管理门面
     * @param sessionId 已存在的 Session ID
     * @return 恢复后的 Agent
     */
    public static Agent resume(HermesConfig config, SessionManager sessionManager, String sessionId) {
        return new Agent(config, sessionManager, sessionId, SessionOpenMode.RESUME);
    }

    private static String generateSessionId() {
        return "cli"
                + Long.toString(System.currentTimeMillis(), 36)
                + Long.toString(ThreadLocalRandom.current().nextLong(36 * 36), 36);
    }

    /** 设置当前平台标识，影响 system prompt 中的平台提示 */
    public void setPlatform(String platform) {
        this.platform = platform;
    }

    /** 设置自定义 sessionId（用于飞书等多平台场景，每个用户独立会话） */
    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
        this.currentSession = sessionManager.getSession(sessionId);
    }

    /** @return 当前 Agent 绑定的 Session ID */
    public String getSessionId() {
        return sessionId;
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
        ensureCurrentSystemPrompt();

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
        ensureCurrentSystemPrompt();

        conversationHistory.add(ModelMessage.user(input));

        int round = 0;
        while (round < maxToolRounds) {
            round++;
            try {
                ContextAssemblyResult context = contextManager.assemble(
                        conversationHistory, buildSystemPrompt(), toolDefinitions);
                ChatCompletionResponse response = modelClient.chatCompletion(context.messages(), toolDefinitions, false);

                ModelMessage assistentMessage = response.getMessage();
                if (assistentMessage == null) {
                    break;
                }
                assistentMessage.ensureMetadata();
                conversationHistory.add(assistentMessage);
                if (response.hasToolCalls()) {
                    List<ToolCall> toolCalls = assistentMessage.getToolCalls();
                    for (ToolCall toolCall : toolCalls) {
                        String result = executeToolCall(toolCall);
                        conversationHistory.add(ModelMessage.tool(result, toolCall.getId()));
                    }
                } else {
                    commitCompletedTurn();
                    return assistentMessage.getContent();
                }

            } catch (ContextWindowExceededException e) {
                logger.warn("Context exceeds model budget: {}", e.getMessage());
                rollbackIncompleteTurn();
                return "Unable to continue because the model context budget was exceeded: " + e.getMessage();
            } catch (IOException e) {
                rollbackIncompleteTurn();
                throw new RuntimeException(e);
            }
        }

        logger.warn("工具调用已达最大轮次 {}，强制终止当前对话", maxToolRounds);
        rollbackIncompleteTurn();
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

    /** 把最近一次完整提交的 transcript 与当前 checkpoint 持久化。 */
    private void persistSession(){
        persistTranscript(lastCommittedHistory);
    }

    /**
     * 将当前完整 turn 提升为新的恢复边界，然后原子保存 Session 及搜索投影。
     */
    private void commitCompletedTurn() {
        lastCommittedHistory.clear();
        lastCommittedHistory.addAll(copyMessages(conversationHistory));
        persistSession();
    }

    /**
     * 模型、工具或预算失败时丢弃活动 turn，恢复到最近一次完整提交的消息序列。
     */
    private void rollbackIncompleteTurn() {
        conversationHistory.clear();
        conversationHistory.addAll(copyMessages(lastCommittedHistory));
        persistSession();
    }

    /**
     * 同步 Session 聚合中的 transcript 与 checkpoint，并交给 SQLite 事务保存。
     *
     * @param transcript 已确认可以作为恢复边界的消息副本
     */
    private void persistTranscript(List<ModelMessage> transcript) {
        currentSession.replaceTranscript(transcript);
        currentSession.setCheckpoint(contextManager.getCheckpoint());
        if (!sessionManager.saveSession(currentSession)) {
            logger.warn("Session {} could not be persisted", sessionId);
        }
    }

    /**
     * 结束当前会话，触发轨迹收集与知识提取。
     *
     * <p>将对话历史写入 {@link TrajectoryCollector}，若正常结束（非异常退出）
     * 则调用 {@link KnowledgeExtractor#onSessionEnd} 提取洞察，并登记待审核候选。
     * 候选不会在此处自动写入正式 Memory 或安装为 Skill。</p>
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
            if (!extractionResult.getLearningCandidateIds().isEmpty()) {
                logger.info("已登记待审核学习候选（未自动生效）: {}", extractionResult.getLearningCandidateIds());
            }
            if(extractionResult.hasSkillCandidate()){
                String skillCandidate = extractionResult.getSkillCandidate();
                logger.info("技能候选: {}", skillCandidate);
            }

        }

        persistSession();
        trajectoryCollector.shutdown();
    }

    /**
     * 从 Session 恢复 transcript，并仅在版本和 turn 边界有效时恢复 checkpoint。
     *
     * <p>system prompt 每次按当前配置重建，不直接复用历史 system 消息；恢复完成后的
     * 消息副本同时作为失败回滚基线。</p>
     */
    private void restoreSessionState(Session session, SessionOpenMode openMode) {
        conversationHistory.clear();
        conversationHistory.add(ModelMessage.system(buildSystemPrompt()));
        if (openMode == SessionOpenMode.RESUME) {
            for (ModelMessage message : session.getTranscript()) {
                if (message == null || "system".equalsIgnoreCase(message.getRole())) continue;
                message.ensureMetadata();
                conversationHistory.add(message.copy());
            }

            ContextCheckpoint persisted = session.getCheckpoint();
            if (persisted != null && !contextManager.restoreCheckpoint(persisted, conversationHistory)) {
                logger.warn(
                        "Ignoring invalid checkpoint while resuming session {} at message {}",
                        sessionId,
                        persisted.getCoveredThroughMessageId());
            }
        }
        lastCommittedHistory.clear();
        lastCommittedHistory.addAll(copyMessages(conversationHistory));
    }

    /** 确保历史首项是按当前配置重新生成的唯一 system prompt。 */
    private void ensureCurrentSystemPrompt() {
        ModelMessage current = ModelMessage.system(buildSystemPrompt());
        if (conversationHistory.isEmpty()) {
            conversationHistory.add(current);
            return;
        }
        if ("system".equalsIgnoreCase(conversationHistory.get(0).getRole())) {
            conversationHistory.set(0, current);
        } else {
            conversationHistory.add(0, current);
        }
    }

    /** 深复制消息列表，避免持久化、压缩和运行历史共享可变消息对象。 */
    private List<ModelMessage> copyMessages(List<ModelMessage> source) {
        List<ModelMessage> copy = new ArrayList<>();
        for (ModelMessage message : source) {
            if (message != null) copy.add(message.copy());
        }
        return copy;
    }

    List<ModelMessage> getConversationHistorySnapshot() {
        return copyMessages(conversationHistory);
    }

    ContextCheckpoint getCheckpointSnapshot() {
        return contextManager.getCheckpoint();
    }

    void shutdownForTest() {
        if (trajectoryCollector != null) trajectoryCollector.shutdown();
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

}
