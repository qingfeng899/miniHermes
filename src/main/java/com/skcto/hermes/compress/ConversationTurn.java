package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ModelMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * <h2>一个完整的对话 Turn</h2>
 *
 * <p>Turn 以 user 消息开始，包含其后的 assistant tool calls、匹配的 tool results，
 * 以及最终 assistant 回复。{@link TurnGrouper} 负责构建并标记其完成状态和协议合法性。</p>
 *
 * <p>该对象是包内协作模型，只由 {@link TurnGrouper} 和 {@link ContextManager} 使用，不参与磁盘持久化，也不属于公共 API。</p>
 *
 * @see TurnGrouper
 * @see ContextManager
 */
final class ConversationTurn {
    private final List<ModelMessage> messages = new ArrayList<>();
    private boolean completed;
    private boolean protocolValid = true;

    void add(ModelMessage message) { messages.add(message); }
    void setCompleted(boolean completed) { this.completed = completed; }
    void invalidate() { this.protocolValid = false; }

    /** @return 该 turn 的只读消息视图 */
    List<ModelMessage> getMessages() { return Collections.unmodifiableList(messages); }

    /** @return 是否已经产生最终 assistant 回复并完成全部工具调用 */
    boolean isCompleted() { return completed; }

    /** @return tool call 与 tool result 的协议顺序是否有效 */
    boolean isProtocolValid() { return protocolValid; }

    /**
     * @return turn 最后一条消息 ID；空 turn 返回 {@code null}
     */
    String getLastMessageId() {
        return messages.isEmpty() ? null : messages.get(messages.size() - 1).getMessageId();
    }
}
