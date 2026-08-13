package com.skcto.hermes.compress;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.ModelMessage;

import java.util.ArrayList;
import java.util.List;

/**
 * <h2>旧版本地摘录器</h2>
 *
 * <p>对消息做无副作用的文本摘录：过滤低信息内容、提取工具结果中的语义字段，
 * 并限制单行长度。它只被兼容类 {@link ContextCompressor} 使用，
 * 新的上下文管理主链路不依赖该类。</p>
 *
 * <p><b>重要约束：</b>不得修改传入 {@link ModelMessage} 的 role、content、tool call 等字段。</p>
 *
 * @see ContextCompressor
 */
@Deprecated(since = "1.0", forRemoval = false)
public class ChatSummarizer {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_LINE_LENGTH = 240;

    /**
     * 将消息列表转换为简短的本地文本摘要。
     *
     * <p><b>Legacy 核心方法：</b>仅用于旧版 {@link ContextCompressor} 的兼容路径。</p>
     *
     * @param messages 原始消息列表；方法只读，不修改消息
     * @return 按角色拼接的摘要文本；无消息时返回“无历史对话”
     */
    public String summarize(List<ModelMessage> messages) {
        if (messages == null || messages.isEmpty()) return "无历史对话";
        List<String> lines = new ArrayList<>();
        for (ModelMessage message : messages) {
            if (message == null || message.getRole() == null) continue;
            String semantic = semanticContent(message);
            if (semantic.isBlank() || isLowInformation(semantic)) continue;
            if (semantic.length() > MAX_LINE_LENGTH) semantic = semantic.substring(0, MAX_LINE_LENGTH) + "…";
            lines.add("[" + message.getRole() + "] " + semantic);
        }
        return String.join("\n", lines);
    }

    private String semanticContent(ModelMessage message) {
        String content = message.getContent() == null ? "" : message.getContent().trim();
        if (!"tool".equalsIgnoreCase(message.getRole()) || content.isBlank()) return content;
        try {
            JsonNode root = MAPPER.readTree(content);
            for (String field : List.of("content", "output", "answer", "data", "result")) {
                if (root.has(field) && root.get(field).isValueNode()) return root.get(field).asText();
            }
        } catch (Exception ignored) {
            // 非 JSON 工具结果本身就是可读语义文本，直接返回。
        }
        return content;
    }

    private boolean isLowInformation(String text) {
        String normalized = text.trim().toLowerCase();
        return normalized.length() <= 2
                || List.of("ok", "okay", "好的", "收到", "明白", "嗯", "哦").contains(normalized);
    }
}
