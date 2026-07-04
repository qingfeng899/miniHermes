package com.skcto.hermes.bean;


import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

/**
 * <h3>LLM API 消息模型</h3>
 * <p>与 OpenAI 兼容的 Chat Completions API 消息格式完全对齐，
 * 用于在 Agent 与 LLM 之间传递对话内容。</p>
 *
 * <h3>支持的消息角色</h3>
 * <table>
 *   <thead><tr><th>role</th><th>含义</th><th>典型用途</th></tr></thead>
 *   <tbody>
 *     <tr><td><code>system</code></td><td>系统指令</td><td>设定 Agent 身份、行为规则、注入记忆</td></tr>
 *     <tr><td><code>user</code></td><td>用户消息</td><td>用户输入的内容</td></tr>
 *     <tr><td><code>assistant</code></td><td>AI 回复</td><td>模型生成的回复，可包含 tool_calls</td></tr>
 *     <tr><td><code>tool</code></td><td>工具结果</td><td>工具执行后的返回值，需携带 tool_call_id</td></tr>
 *   </tbody>
 * </table>
 *
 * <h3>两种内容模式</h3>
 * <ul>
 *   <li><b>纯文本</b> — {@code content} 字段为普通字符串，适用于大多数场景</li>
 *   <li><b>多模态</b> — {@code contentParts} 字段为 {@link ContentPart} 列表，支持文本+图片混合</li>
 * </ul>
 *
 * <h3>OpenAI Chat Completions API 格式</h3>
 * <p>发送到 {@code POST /v1/chat/completions} 的请求体结构：</p>
 * <pre>{@code
 * {
 *   "model": "qwen3.5-plus",
 *   "messages": [
 *     {
 *       "role": "system",
 *       "content": "你是一个有帮助的助手。"
 *     },
 *     {
 *       "role": "user",
 *       "content": "北京今天天气怎么样？"
 *     },
 *     {
 *       "role": "assistant",
 *       "content": null,
 *       "tool_calls": [{
 *         "id": "call_abc123",
 *         "type": "function",
 *         "function": {
 *           "name": "get_weather",
 *           "arguments": "{\"city\": \"北京\"}"
 *         }
 *       }]
 *     },
 *     {
 *       "role": "tool",
 *       "tool_call_id": "call_abc123",
 *       "content": "{\"temperature\": 25, \"condition\": \"晴\"}"
 *     }
 *   ],
 *   "tools": [{
 *     "type": "function",
 *     "function": {
 *       "name": "get_weather",
 *       "description": "查询城市天气",
 *       "parameters": {
 *         "type": "object",
 *         "properties": {
 *           "city": { "type": "string", "description": "城市名" }
 *         },
 *         "required": ["city"]
 *       }
 *     }
 *   }]
 * }
 * }</pre>
 *
 * <h3>使用示例</h3>
 * <pre>{@code
 * // 静态工厂方法快速创建
 * ModelMessage sys  = ModelMessage.system("你是一个有帮助的助手");
 * ModelMessage usr  = ModelMessage.user("今天天气怎么样？");
 * ModelMessage asst = ModelMessage.assistant("让我查一下");
 * ModelMessage tool = ModelMessage.tool("{\"temp\": 25}", "call_abc123");
 *
 * // 序列化为 JSON 发送给 LLM API
 * JsonNode json = sys.toJsonNode();
 * }</pre>
 *
 * @see ToolCall
 * @see ContentPart
 */
public class ModelMessage {

    /** 消息角色：system / user / assistant / tool */
    private String role;

    /** 消息文本内容（纯文本模式） */
    private String content;

    /** 消息发送者名称（可选） */
    private String name;

    /** AI 请求调用的工具列表（仅 assistant 角色使用） */
    @JsonProperty("tool_calls")
    private List<ToolCall> toolCalls;

    /** 关联的工具调用 ID（仅 tool 角色使用，对应 ToolCall.id） */
    @JsonProperty("tool_call_id")
    private String toolCallId;

    /** 多模态内容块列表（文本+图片混合模式） */
    private List<ContentPart> contentParts;

    /** 无参构造，用于反序列化 */
    public ModelMessage() {}

    /**
     * 基础构造器
     *
     * @param role    消息角色（system / user / assistant / tool）
     * @param content 消息文本内容
     */
    public ModelMessage(String role, String content) {
        this.role = role;
        this.content = content;
    }

    // ══════════ 静态工厂方法 ══════════

    /**
     * 创建系统消息
     *
     * @param content 系统指令内容（身份设定、行为规则等）
     * @return role=system 的消息
     */
    public static ModelMessage system(String content) {
        return new ModelMessage("system", content);
    }

    /**
     * 创建用户消息
     *
     * @param content 用户输入内容
     * @return role=user 的消息
     */
    public static ModelMessage user(String content) {
        return new ModelMessage("user", content);
    }

    /**
     * 创建 AI 助手消息
     *
     * @param content 模型生成的回复内容
     * @return role=assistant 的消息
     */
    public static ModelMessage assistant(String content) {
        return new ModelMessage("assistant", content);
    }

    /**
     * 创建工具结果消息
     *
     * @param content    工具执行结果的 JSON 字符串
     * @param toolCallId 关联的工具调用 ID（对应 ToolCall.id）
     * @return role=tool 的消息
     */
    public static ModelMessage tool(String content, String toolCallId) {
        ModelMessage msg = new ModelMessage("tool", content);
        msg.toolCallId = toolCallId;
        return msg;
    }

    // Getters and setters
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public List<ToolCall> getToolCalls() { return toolCalls; }
    public void setToolCalls(List<ToolCall> toolCalls) { this.toolCalls = toolCalls; }

    public String getToolCallId() { return toolCallId; }
    public void setToolCallId(String toolCallId) { this.toolCallId = toolCallId; }

    public List<ContentPart> getContentParts() { return contentParts; }
    public void setContentParts(List<ContentPart> contentParts) { this.contentParts = contentParts; }

    // ══════════ 序列化 ══════════

    /**
     * 将本消息转换为 Jackson {@link JsonNode}，用于发送给 LLM API。
     *
     * <p>自动处理 null 字段（不输出 null 键），确保 JSON 干净简洁。
     * 字段名遵循 OpenAI 规范（如 {@code tool_calls}、{@code tool_call_id}）。
     *
     * @return 可直接嵌入请求体的 JsonNode
     */
    public JsonNode toJsonNode() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode json = mapper.createObjectNode();
        json.put("role", role);
        if (content != null) {
            json.put("content", content);
        }
        if (name != null) {
            json.put("name", name);
        }
        if (toolCalls != null && !toolCalls.isEmpty()) {
            json.set("tool_calls", mapper.valueToTree(toolCalls));
        }
        if (toolCallId != null) {
            json.put("tool_call_id", toolCallId);
        }
        return json;
    }

    /**
     * 批量转换消息列表为 JsonNode 列表。
     *
     * @param messages 消息列表
     * @return JsonNode 列表，可直接放入 API 请求的 messages 数组
     */
    public static List<JsonNode> toJsonNodeList(List<ModelMessage> messages) {
        List<JsonNode> result = new ArrayList<>();
        for (ModelMessage msg : messages) {
            result.add(msg.toJsonNode());
        }
        return result;
    }




}
