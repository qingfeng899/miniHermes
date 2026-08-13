package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.bean.ToolCall;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * <h2>对话 Turn 分组器</h2>
 *
 * <p>包内辅助类。把扁平的模型协议消息划分为完整 turn，并验证 assistant tool call 与 tool result
 * 是否一一对应。{@link ContextManager} 依赖分组结果决定哪些旧 turn 可以进入 checkpoint，
 * 哪些活动 turn 必须逐字保留。</p>
 *
 * <h3>协议边界</h3>
 * <ul>
 *   <li>user 消息开始一个新 turn；</li>
 *   <li>assistant 的 tool_calls 创建待完成调用集合；</li>
 *   <li>tool 消息必须携带匹配且未重复的 tool_call_id；</li>
 *   <li>只有无待处理工具调用且出现最终 assistant 回复时，turn 才算完成。</li>
 * </ul>
 *
 * @see ConversationTurn
 * @see ContextManager
 */
final class TurnGrouper {

    /**
     * 将 transcript 划分为 turn。
     *
     * <p><b>核心方法：</b>保证上下文压缩不会拆开工具调用链。</p>
     *
     * @param transcript canonical transcript 的消息副本；system 消息会被忽略
     * @return 按原顺序排列的 turn 列表
     */
    List<ConversationTurn> group(List<ModelMessage> transcript) {
        List<ConversationTurn> turns = new ArrayList<>();
        ConversationTurn current = null;
        Set<String> pendingToolCalls = new HashSet<>();
        Set<String> seenToolResults = new HashSet<>();
        boolean finalAssistantSeen = false;

        for (ModelMessage message : transcript) {
            if (message == null || "system".equalsIgnoreCase(message.getRole())) continue;
            message.ensureMetadata();
            String role = message.getRole() == null ? "" : message.getRole().toLowerCase();

            if ("user".equals(role)) {
                if (current != null) {
                    current.setCompleted(finalAssistantSeen && pendingToolCalls.isEmpty());
                    turns.add(current);
                }
                current = new ConversationTurn();
                pendingToolCalls = new HashSet<>();
                seenToolResults = new HashSet<>();
                finalAssistantSeen = false;
                current.add(message);
                continue;
            }

            if (current == null) {
                current = new ConversationTurn();
                current.invalidate();
            }
            current.add(message);

            if ("assistant".equals(role)) {
                List<ToolCall> toolCalls = message.getToolCalls();
                if (toolCalls != null && !toolCalls.isEmpty()) {
                    if (!pendingToolCalls.isEmpty()) current.invalidate();
                    for (ToolCall call : toolCalls) {
                        if (call == null || call.getId() == null || !pendingToolCalls.add(call.getId())) {
                            current.invalidate();
                        }
                    }
                    finalAssistantSeen = false;
                } else {
                    if (!pendingToolCalls.isEmpty()) current.invalidate();
                    finalAssistantSeen = true;
                }
            } else if ("tool".equals(role)) {
                String toolCallId = message.getToolCallId();
                if (toolCallId == null || !pendingToolCalls.remove(toolCallId) || !seenToolResults.add(toolCallId)) {
                    current.invalidate();
                }
            } else {
                current.invalidate();
            }
        }

        if (current != null) {
            current.setCompleted(finalAssistantSeen && pendingToolCalls.isEmpty());
            turns.add(current);
        }
        return turns;
    }
}
