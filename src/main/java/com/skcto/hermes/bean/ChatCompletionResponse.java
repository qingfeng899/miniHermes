package com.skcto.hermes.bean;

/**
 * <h3>LLM Chat Completions API 响应模型</h3>
 * <p>封装 OpenAI 兼容 API 返回的单条 Choice 数据，
 * 由 {@link com.skcto.hermes.http.ModelClient} 解析 HTTP 响应后填充。</p>
 *
 * <h3>字段说明</h3>
 * <table>
 *   <thead><tr><th>字段</th><th>JSON 路径</th><th>含义</th></tr></thead>
 *   <tbody>
 *     <tr><td>{@code message}</td><td>choices[0].message</td><td>模型生成的消息（含 content、tool_calls 等）</td></tr>
 *     <tr><td>{@code finishReason}</td><td>choices[0].finish_reason</td><td>生成结束原因（stop / tool_calls / length）</td></tr>
 *     <tr><td>{@code usage}</td><td>usage</td><td>本次请求的 Token 消耗统计</td></tr>
 *   </tbody>
 * </table>
 *
 * <h3>典型 API 响应结构</h3>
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
 *
 * <h3>使用示例</h3>
 * <pre>{@code
 * ChatCompletionResponse resp = modelClient.chat(messages);
 *
 * if (resp.hasToolCalls()) {
 *     // 模型请求调用工具 → 执行工具 → 将结果作为 tool 消息回传
 *     for (ToolCall call : resp.getMessage().getToolCalls()) { ... }
 * } else {
 *     // 模型直接回复 → 将 assistant 消息加入会话
 *     String reply = resp.getMessage().getContent();
 * }
 * }</pre>
 *
 * @see ModelMessage
 * @see Usage
 */
public class ChatCompletionResponse {

    /** 模型生成的消息（含 role、content、tool_calls 等） */
    private ModelMessage message;

    /**
     * 生成结束原因：
     * <ul>
     *   <li>{@code stop} — 模型自然结束</li>
     *   <li>{@code tool_calls} — 模型请求调用工具</li>
     *   <li>{@code length} — 达到最大 token 限制</li>
     * </ul>
     */
    private String finishReason;

    /** 本次请求的 Token 消耗统计 */
    private Usage usage;

    public ModelMessage getMessage() {
        return message;
    }

    public void setMessage(ModelMessage message) {
        this.message = message;
    }

    public String getFinishReason() {
        return finishReason;
    }

    public void setFinishReason(String finishReason) {
        this.finishReason = finishReason;
    }

    public Usage getUsage() {
        return usage;
    }

    public void setUsage(Usage usage) {
        this.usage = usage;
    }

    /**
     * 判断模型是否请求调用工具。
     *
     * <p>Agent 主循环根据此方法决定下一步行为：
     * {@code true} → 执行工具并将结果回传模型；{@code false} → 直接输出回复内容。
     *
     * @return {@code true} 表示 message 中包含非空的 tool_calls 列表
     */
    public boolean hasToolCalls() {
        return message != null && message.getToolCalls() != null && !message.getToolCalls().isEmpty();
    }
}