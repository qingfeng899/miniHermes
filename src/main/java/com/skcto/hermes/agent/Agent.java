package com.skcto.hermes.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.TreeNode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.*;
import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.http.ModelClient;
import com.skcto.hermes.tool.ToolRegistry;
import org.slf4j.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.*;

import static org.slf4j.LoggerFactory.getLogger;

/**
 * <h3>对话执行引擎（Agent）</h3>
 *
 * <p>该类负责把一条用户输入扩展为完整的多轮执行闭环：
 * user 消息入历史 -> 请求模型 -> 执行工具调用 -> 回填 tool 结果 -> 再次请求模型，
 * 直到得到最终可展示的 assistant 文本。</p>
 *
 * <h3>核心职责</h3>
 * <ul>
 *   <li>维护 {@code conversationHistory}，保证上下文连续性。</li>
 *   <li>组织模型调用与工具分发，驱动“模型-工具-模型”循环。</li>
 *   <li>将已注册工具转换为 LLM 可识别的函数定义列表。</li>
 * </ul>
 *
 * <h3>协议约束（重要）</h3>
 * <p>当模型返回 {@code tool_calls} 时，必须先将 assistant 消息写入历史，
 * 再追加 {@code role=tool} 的结果消息。若顺序错误，上游 Chat Completions
 * API 会返回 “Messages with role 'tool' must be a response ...” 之类的 400 错误。</p>
 *
 * @see ModelClient
 * @see ToolRegistry
 * @see ModelMessage
 */
public class Agent {
    private static final Logger logger = getLogger(Agent.class);
    private final HermesConfig config;
    private final ModelClient  modelClient;

    private final ToolRegistry toolRegistry= ToolRegistry.getInstance();

    private final List<Map<String, Object>> toolsDefinition ;

    private final List<ModelMessage> conversationHistory = new ArrayList<>();

    public Agent(HermesConfig config) {
        this.config = config;
        this.modelClient = new ModelClient(config);

        //初始化工具注册表
        ToolRegistry.initialize();
        //构建晚于工具注册表
        this.toolsDefinition = buildToolsDefinition();
    }

//    //初始化tool
//    private void initializeTools() {
//        // 这里可以注册一些默认工具
//        ToolRegistry.initialize();
//    }

    /**
     * 拿到 注册的工具的LLM可识别的函数调用格式
     * @return List.of(toolDefinition)
     */
    private List<Map<String, Object>> buildToolsDefinition() {
        assert toolRegistry != null;
        Set<String> allToolNames = new HashSet<>(toolRegistry.getAllToolNames());
        return toolRegistry.getDefinitions(allToolNames);
    }

    public void run() {
        //字符流 读取输入
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));

        //循环
        while (true) {
            try {
                System.out.println("你：");
                String input = reader.readLine();

                //防止空指针
                if (input == null) {
                    continue;
                }

                if (input.equalsIgnoreCase("exit")) {
                    System.out.println("正在退出");
                    break;
                }

                //处理用户问题
                processUserMessage(input);

            } catch (IOException e) {
                logger.error("Error reading input or communicating with model: ", e);
            }
        }
        System.out.println("Bye~");

    }

    /**
     * 将用户提示词发送给模型调用
     * @param input
     */
    private void processUserMessage(String input) {
        conversationHistory.add(ModelMessage.user(input));

        while (true) {
            try {
                ChatCompletionResponse response = modelClient.chatCompletion(conversationHistory, toolsDefinition, false);

                ModelMessage assistentMessage = response.getMessage();
                if(assistentMessage == null){
                    break;
                }
                conversationHistory.add(assistentMessage);
                if (response.hasToolCalls()){
                    //有工具调用，打印模型回答
                    if (assistentMessage.getContent()!=null) {
                        System.out.println("\nAI:"+assistentMessage.getContent());
                    }
                    //执行工具
                    List<ToolCall> toolCalls = assistentMessage.getToolCalls();
                    for (ToolCall toolCall : toolCalls) {
                        String result = executeToolCall(toolCall);
                        //工具调用结果直接加到聊天历史中
                        conversationHistory.add(ModelMessage.tool(result,toolCall.getId()));
                    }

                }else {
                    //没有工具调用
                    String content = assistentMessage.getContent();
                    System.out.println("\nAI:"+content);
                    break;
                }

            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

    }

    /**
     * 执行工具的方法
     * @param toolCall
     * @return 工具执行结果的 JSON 字符串
     */
    private String executeToolCall(ToolCall toolCall) throws JsonProcessingException {
        Function function = toolCall.getFunction();
        String arguments = function.getArguments();

        //解析一下字符串参数
        ObjectMapper mapper = new ObjectMapper();

        Map<String,Object> args = mapper.readValue(arguments, Map.class);
        return toolRegistry.dispatch(function.getName(), args);
    }


}
