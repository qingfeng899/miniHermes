package com.skcto.hermes.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.skcto.hermes.bean.*;
import com.skcto.hermes.config.HermesConfig;
import okhttp3.*;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.slf4j.LoggerFactory.getLogger;

/**
 * 智能体核心类 — 负责单次对话的完整生命周期
 *
 * <h3>主要作用</h3>
 * <ul>
 *   <li>管理对话生命周期 — 创建会话、维护上下文、关闭清理</li>
 *   <li>协调模型调用与工具执行 — 驱动"请求→响应→工具→回传"多轮循环</li>
 *   <li>处理记忆持久化 — 将消息历史与工具轨迹写入本地存储</li>
 *   <li>实现自我学习闭环 — 从会话中提取洞察与技能，更新知识库</li>
 * </ul>
 */
public class Agent {
    private static final Logger logger = getLogger(Agent.class);

    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");

    private final HermesConfig config;
    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;

    public Agent(HermesConfig config) {
        this.config = config;
        this.httpClient = new OkHttpClient();
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 向 LLM 发送聊天请求
     *
     * @param messages 会话消息列表（包含 system / user / assistant / tool 等角色）
     * @param tools    可用工具列表（OpenAI function calling 格式的 Map）
     * @param stream   是否使用流式响应
     * @return LLM 的响应解析结果
     */
    public ChatCompletionResponse chatCompletion(
            List<ModelMessage> messages,
            List<Map<String, Object>> tools,
            boolean stream) throws IOException {

        String baseUrl = config.getBaseUrl();
        String apiKey = config.getApiKey();
        String model = config.getCurrentModel();

        // 构建请求体数据（JSON 格式）
        ObjectNode requestBody = objectMapper.createObjectNode();
        requestBody.put("model", model);

        // 将会话历史记录添加到请求体中
        ArrayNode messagesArray = objectMapper.createArrayNode();
        for (ModelMessage message : messages) {
            messagesArray.add(message.toJsonNode());
        }
        requestBody.set("messages", messagesArray);

        if (tools != null && !tools.isEmpty()) {
            // 将可用工具列表添加到请求体中（function calling 格式）
            ArrayNode toolsArray = objectMapper.createArrayNode();
            for (Map<String, Object> tool : tools) {
                toolsArray.add(objectMapper.valueToTree(tool));
            }
            requestBody.set("tools", toolsArray);
        }
        requestBody.put("stream", stream);
        requestBody.put("temperature", 0.7);
        requestBody.put("max_tokens", 4096);

        // 将 JSON 对象序列化为字符串，封装为 OkHttp RequestBody
        RequestBody body = RequestBody.create(
                objectMapper.writeValueAsString(requestBody), JSON_MEDIA_TYPE);

        // 构建 HTTP 请求
        Request.Builder requestBuilder = new Request.Builder()
                .url(baseUrl + "/chat/completions")
                .post(body)
                .header("Content-Type", "application/json");

        // 传入 apiKey 进行身份认证
        requestBuilder.header("Authorization", "Bearer " + apiKey);

        Request request = requestBuilder.build();

        // 执行请求并获取响应
        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "Unknown error";
                throw new IOException("API request failed: " + response.code() + " - " + errorBody);
            }

            String responseBody = response.body().string();
            JsonNode root = objectMapper.readTree(responseBody);

            return parseCompletionResponse(root);
        }
    }

    /**
     * 解析 LLM 返回的响应数据
     *
     * 标准 OpenAI 格式示例：
     * <pre>{@code
     * {
     *   "choices": [{
     *     "message": {
     *       "role": "assistant",
     *       "content": "我来帮你查询天气",
     *       "tool_calls": [{
     *         "id": "call_abc",
     *         "type": "function",
     *         "function": {
     *           "name": "get_weather",
     *           "arguments": "{\"city\": \"beijing\"}"
     *         }
     *       }]
     *     },
     *     "finish_reason": "tool_calls"
     *   }],
     *   "usage": {
     *     "prompt_tokens": 120,
     *     "completion_tokens": 35,
     *     "total_tokens": 155
     *   }
     * }
     * }</pre>
     */
    private ChatCompletionResponse parseCompletionResponse(JsonNode root) {
        ChatCompletionResponse result = new ChatCompletionResponse();

        // 解析 choices 数组（取第一个 choice）
        JsonNode choicesNode = root.get("choices");
        if (choicesNode != null && choicesNode.isArray() && choicesNode.size() > 0) {
            JsonNode firstChoice = choicesNode.get(0);
            JsonNode messageNode = firstChoice.get("message");

            if (messageNode != null) {
                ModelMessage msg = new ModelMessage();

                // 解析 role
                if (messageNode.has("role")) {
                    msg.setRole(messageNode.get("role").asText());
                }

                // 解析 content
                if (messageNode.has("content") && !messageNode.get("content").isNull()) {
                    msg.setContent(messageNode.get("content").asText());
                }

                // 解析 tool_calls
                if (messageNode.has("tool_calls") && !messageNode.get("tool_calls").isNull()) {
                    ArrayNode toolCallsArray = (ArrayNode) messageNode.get("tool_calls");
                    if (toolCallsArray != null && toolCallsArray.size() > 0) {
                        List<ToolCall> toolCalls = new ArrayList<>();
                        for (int i = 0; i < toolCallsArray.size(); i++) {
                            JsonNode tc = toolCallsArray.get(i);
                            ToolCall toolCall = new ToolCall();

                            if (tc.has("id")) {
                                toolCall.setId(tc.get("id").asText());
                            }
                            if (tc.has("type")) {
                                toolCall.setType(tc.get("type").asText());
                            }

                            JsonNode functionObj = tc.get("function");
                            if (functionObj != null) {
                                Function function = new Function();
                                if (functionObj.has("name")) {
                                    function.setName(functionObj.get("name").asText());
                                }
                                if (functionObj.has("arguments")) {
                                    function.setArguments(functionObj.get("arguments").asText());
                                }
                                toolCall.setFunction(function);
                            }
                            toolCalls.add(toolCall);
                        }
                        msg.setToolCalls(toolCalls);
                    }
                }

                result.setMessage(msg);

                // 解析 finish_reason
                if (firstChoice.has("finish_reason")) {
                    result.setFinishReason(firstChoice.get("finish_reason").asText());
                }
            }
        }

        // 解析 usage（token 消耗统计）
        if (root.has("usage") && !root.get("usage").isNull()) {
            JsonNode usage = root.get("usage");
            Usage usageInfo = new Usage();

            if (usage.has("prompt_tokens")) {
                usageInfo.setPromptTokens(usage.get("prompt_tokens").asInt());
            }
            if (usage.has("completion_tokens")) {
                usageInfo.setCompletionTokens(usage.get("completion_tokens").asInt());
            }
            if (usage.has("total_tokens")) {
                usageInfo.setTotalTokens(usage.get("total_tokens").asInt());
            }

            result.setUsage(usageInfo);
        }

        return result;
    }

}
