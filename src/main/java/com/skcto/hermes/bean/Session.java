package com.skcto.hermes.bean;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Persisted session containing the canonical transcript and derived checkpoint. */
public class Session {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public final String id;
    public final List<Message> messages;
    public final Map<String, Object> metadata;
    public long lastActivity;
    public String platform;
    public String chatId;
    public String chatName;
    public String chatType;
    public String userId;
    public String userName;
    public String threadId;
    private ContextCheckpoint checkpoint;

    public Session(String id) {
        this.id = id;
        this.messages = new ArrayList<>();
        this.metadata = new HashMap<>();
        this.lastActivity = System.currentTimeMillis();
        this.chatType = "dm";
    }

    public void addMessage(String role, String content) {
        messages.add(new Message(role, content, System.currentTimeMillis()));
        lastActivity = System.currentTimeMillis();
    }

    public void replaceTranscript(List<ModelMessage> transcript) {
        messages.clear();
        for (ModelMessage modelMessage : transcript) {
            if (modelMessage != null && modelMessage.getRole() != null) {
                messages.add(Message.fromModelMessage(modelMessage));
            }
        }
        lastActivity = System.currentTimeMillis();
    }

    public List<ModelMessage> getTranscript() {
        List<ModelMessage> transcript = new ArrayList<>();
        for (Message message : messages) {
            transcript.add(message.toModelMessage());
        }
        return transcript;
    }

    public ContextCheckpoint getCheckpoint() {
        return checkpoint == null ? null : checkpoint.copy();
    }

    public void setCheckpoint(ContextCheckpoint checkpoint) {
        this.checkpoint = checkpoint == null ? null : checkpoint.copy();
    }

    public void setMetadata(String key, Object value) { metadata.put(key, value); }
    public Object getMetadata(String key) { return metadata.get(key); }

    public ObjectNode toJson() {
        ObjectNode json = MAPPER.createObjectNode();
        json.put("schema_version", 2);
        json.put("id", id);
        json.put("lastActivity", lastActivity);
        if (platform != null) json.put("platform", platform);
        if (chatId != null) json.put("chat_id", chatId);
        if (chatName != null) json.put("chat_name", chatName);
        if (chatType != null) json.put("chat_type", chatType);
        if (userId != null) json.put("user_id", userId);
        if (userName != null) json.put("user_name", userName);
        if (threadId != null) json.put("thread_id", threadId);

        var transcript = json.putArray("transcript");
        for (Message msg : messages) {
            ObjectNode node = transcript.addObject();
            node.put("id", msg.id());
            node.put("role", msg.role());
            if (msg.content() != null) node.put("content", msg.content());
            node.put("timestamp", msg.timestamp());
            if (!msg.toolCalls().isEmpty()) node.set("tool_calls", MAPPER.valueToTree(msg.toolCalls()));
            if (msg.toolCallId() != null) node.put("tool_call_id", msg.toolCallId());
        }
        if (checkpoint != null) json.set("checkpoint", MAPPER.valueToTree(checkpoint));
        json.set("metadata", MAPPER.valueToTree(metadata));
        return json;
    }

    public static Session fromJson(String id, ObjectNode json) {
        Session session = new Session(id);
        session.lastActivity = json.path("lastActivity").asLong(System.currentTimeMillis());
        session.platform = json.path("platform").asText(null);
        session.chatId = json.path("chat_id").asText(null);
        session.chatName = json.path("chat_name").asText(null);
        session.chatType = json.path("chat_type").asText("dm");
        session.userId = json.path("user_id").asText(null);
        session.userName = json.path("user_name").asText(null);
        session.threadId = json.path("thread_id").asText(null);

        var transcriptNode = json.has("transcript") ? json.path("transcript") : json.path("messages");
        int legacyIndex = 0;
        for (var msgNode : transcriptNode) {
            List<ToolCall> toolCalls = List.of();
            if (msgNode.has("tool_calls") && msgNode.get("tool_calls").isArray()) {
                toolCalls = MAPPER.convertValue(msgNode.get("tool_calls"), new TypeReference<>() {});
            }
            String messageId = msgNode.path("id").asText(null);
            if (messageId == null || messageId.isBlank()) {
                messageId = "legacy-" + String.format("%06d", legacyIndex);
            }
            session.messages.add(new Message(
                    messageId,
                    msgNode.path("role").asText(),
                    msgNode.has("content") ? msgNode.path("content").asText(null) : null,
                    toolCalls,
                    msgNode.path("tool_call_id").asText(null),
                    msgNode.path("timestamp").asLong(System.currentTimeMillis() + legacyIndex)));
            legacyIndex++;
        }

        if (json.has("checkpoint") && json.get("checkpoint").isObject()) {
            session.checkpoint = MAPPER.convertValue(json.get("checkpoint"), ContextCheckpoint.class);
        }
        var metadataNode = json.path("metadata");
        if (metadataNode.isObject()) {
            metadataNode.fields().forEachRemaining(entry ->
                    session.metadata.put(entry.getKey(), MAPPER.convertValue(entry.getValue(), Object.class)));
        }
        return session;
    }
}
