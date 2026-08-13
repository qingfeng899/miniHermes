package com.skcto.hermes.compress;

import com.skcto.hermes.bean.Function;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.bean.ToolCall;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TurnGrouperTest {
    private final TurnGrouper grouper = new TurnGrouper();

    @Test
    void groupsMultiToolConversationAsOneCompletedTurn() {
        List<ConversationTurn> turns = grouper.group(List.of(
                ModelMessage.user("inspect"), toolCallingAssistant("call-a", "call-b"),
                ModelMessage.tool("A", "call-a"), ModelMessage.tool("B", "call-b"),
                ModelMessage.assistant("complete")));
        assertEquals(1, turns.size());
        assertTrue(turns.get(0).isCompleted());
        assertTrue(turns.get(0).isProtocolValid());
        assertEquals(5, turns.get(0).getMessages().size());
    }

    @Test
    void keepsToolRoundActiveUntilFinalAssistantMessage() {
        List<ConversationTurn> turns = grouper.group(List.of(
                ModelMessage.user("inspect"), toolCallingAssistant("call-a"),
                ModelMessage.tool("A", "call-a")));
        assertFalse(turns.get(0).isCompleted());
        assertTrue(turns.get(0).isProtocolValid());
    }

    @Test
    void rejectsOrphanedAndDuplicatedToolResults() {
        List<ConversationTurn> orphan = grouper.group(List.of(
                ModelMessage.user("inspect"), ModelMessage.tool("A", "missing")));
        assertFalse(orphan.get(0).isProtocolValid());

        List<ConversationTurn> duplicate = grouper.group(List.of(
                ModelMessage.user("inspect"), toolCallingAssistant("call-a"),
                ModelMessage.tool("A", "call-a"), ModelMessage.tool("A again", "call-a"),
                ModelMessage.assistant("done")));
        assertFalse(duplicate.get(0).isProtocolValid());
    }

    private ModelMessage toolCallingAssistant(String... ids) {
        ModelMessage assistant = ModelMessage.assistant(null);
        assistant.setToolCalls(java.util.Arrays.stream(ids).map(id -> {
            ToolCall call = new ToolCall();
            call.setId(id);
            Function function = new Function();
            function.setName("test_tool");
            function.setArguments("{}");
            call.setFunction(function);
            return call;
        }).toList());
        return assistant;
    }
}
