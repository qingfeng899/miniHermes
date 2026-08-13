package com.skcto.hermes.bean;

import java.util.List;
import java.util.UUID;

/** Protocol-complete persisted transcript entry. */
public record Message(
        String id,
        String role,
        String content,
        List<ToolCall> toolCalls,
        String toolCallId,
        long timestamp) {

    public Message {
        id = (id == null || id.isBlank()) ? UUID.randomUUID().toString() : id;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        timestamp = timestamp <= 0 ? System.currentTimeMillis() : timestamp;
    }

    public Message(String role, String content, long timestamp) {
        this(null, role, content, List.of(), null, timestamp);
    }

    public static Message fromModelMessage(ModelMessage message) {
        message.ensureMetadata();
        return new Message(
                message.getMessageId(),
                message.getRole(),
                message.getContent(),
                message.getToolCalls(),
                message.getToolCallId(),
                message.getTimestamp());
    }

    public ModelMessage toModelMessage() {
        ModelMessage message = new ModelMessage(role, content);
        message.setMessageId(id);
        message.setTimestamp(timestamp);
        message.setToolCalls(toolCalls.isEmpty() ? null : toolCalls);
        message.setToolCallId(toolCallId);
        return message;
    }
}
