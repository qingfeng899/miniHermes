package com.skcto.hermes.bean;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** OpenAI-compatible message plus local transcript metadata. */
public class ModelMessage {
    private String messageId = UUID.randomUUID().toString();
    private long timestamp = System.currentTimeMillis();
    private String role;
    private String content;
    private String name;

    @JsonProperty("tool_calls")
    private List<ToolCall> toolCalls;

    @JsonProperty("tool_call_id")
    private String toolCallId;

    private List<ContentPart> contentParts;

    public ModelMessage() {
    }

    public ModelMessage(String role, String content) {
        this.role = role;
        this.content = content;
    }

    public static ModelMessage system(String content) {
        return new ModelMessage("system", content);
    }

    public static ModelMessage user(String content) {
        return new ModelMessage("user", content);
    }

    public static ModelMessage assistant(String content) {
        return new ModelMessage("assistant", content);
    }

    public static ModelMessage tool(String content, String toolCallId) {
        ModelMessage msg = new ModelMessage("tool", content);
        msg.toolCallId = toolCallId;
        return msg;
    }

    public void ensureMetadata() {
        if (messageId == null || messageId.isBlank()) {
            messageId = UUID.randomUUID().toString();
        }
        if (timestamp <= 0) {
            timestamp = System.currentTimeMillis();
        }
    }

    public ModelMessage copy() {
        ModelMessage copy = new ModelMessage();
        copy.messageId = messageId;
        copy.timestamp = timestamp;
        copy.role = role;
        copy.content = content;
        copy.name = name;
        copy.toolCallId = toolCallId;
        if (toolCalls != null) {
            copy.toolCalls = new ArrayList<>();
            for (ToolCall source : toolCalls) {
                ToolCall target = new ToolCall();
                target.setId(source.getId());
                target.setType(source.getType());
                if (source.getFunction() != null) {
                    Function function = new Function();
                    function.setName(source.getFunction().getName());
                    function.setArguments(source.getFunction().getArguments());
                    target.setFunction(function);
                }
                copy.toolCalls.add(target);
            }
        }
        if (contentParts != null) {
            copy.contentParts = new ArrayList<>(contentParts);
        }
        return copy;
    }

    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }
    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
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

    /** Serialize only provider protocol fields; local IDs/timestamps remain local. */
    public JsonNode toJsonNode() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode json = mapper.createObjectNode();
        json.put("role", role);
        if (content != null) json.put("content", content);
        if (name != null) json.put("name", name);
        if (toolCalls != null && !toolCalls.isEmpty()) json.set("tool_calls", mapper.valueToTree(toolCalls));
        if (toolCallId != null) json.put("tool_call_id", toolCallId);
        if (contentParts != null && !contentParts.isEmpty()) json.set("content", mapper.valueToTree(contentParts));
        return json;
    }

    public static List<JsonNode> toJsonNodeList(List<ModelMessage> messages) {
        List<JsonNode> result = new ArrayList<>();
        for (ModelMessage msg : messages) {
            if (msg != null) result.add(msg.toJsonNode());
        }
        return result;
    }
}
