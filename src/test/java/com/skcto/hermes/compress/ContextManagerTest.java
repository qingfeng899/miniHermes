package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.Function;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.bean.ToolCall;
import com.skcto.hermes.config.HermesConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ContextManagerTest {
    @TempDir Path tempDir;

    @Test
    void compactsOldTurnsWithoutMutatingTranscriptOrLatestUserRequest() throws Exception {
        List<ModelMessage> transcript = longCompletedTurns(4);
        ModelMessage activeUser = ModelMessage.user("LATEST-REQUEST-必须逐字保留");
        transcript.add(activeUser);
        String before = fingerprint(transcript);
        ContextManager manager = new ContextManager(config(2400, 300, 100, 0.45, 0.30, 1), deterministicSummarizer());

        ContextAssemblyResult result = manager.assemble(transcript, "system", List.of());

        assertTrue(result.compacted());
        assertNotNull(result.checkpoint());
        assertEquals(before, fingerprint(transcript));
        assertTrue(result.messages().stream().anyMatch(m -> activeUser.getContent().equals(m.getContent())));
        assertTrue(result.estimatedTokens() <= result.inputBudget());
    }

    @Test
    void activeToolBundleSurvivesCompactionInProtocolOrder() throws Exception {
        List<ModelMessage> transcript = longCompletedTurns(4);
        ModelMessage user = ModelMessage.user("active tool request");
        ModelMessage assistantCall = toolCallingAssistant("call-a", "call-b");
        ModelMessage toolA = ModelMessage.tool("A", "call-a");
        ModelMessage toolB = ModelMessage.tool("B", "call-b");
        transcript.addAll(List.of(user, assistantCall, toolA, toolB));
        ContextManager manager = new ContextManager(config(2600, 300, 100, 0.45, 0.30, 1), deterministicSummarizer());

        List<ModelMessage> request = manager.assemble(transcript, "system", List.of()).messages();
        int assistantIndex = indexOfId(request, assistantCall.getMessageId());
        assertTrue(assistantIndex > 0);
        assertEquals(toolA.getMessageId(), request.get(assistantIndex + 1).getMessageId());
        assertEquals(toolB.getMessageId(), request.get(assistantIndex + 2).getMessageId());
    }

    @Test
    void recentCompletedAssistantAndToolResultsRemainVisible() throws Exception {
        List<ModelMessage> transcript = longCompletedTurns(4);
        ModelMessage recentUser = ModelMessage.user("recent-tool-turn");
        ModelMessage assistantCall = toolCallingAssistant("recent-call");
        ModelMessage toolResult = ModelMessage.tool("recent-result", "recent-call");
        ModelMessage finalAssistant = ModelMessage.assistant("recent-final-answer");
        ModelMessage latestUser = ModelMessage.user("next exact request");
        transcript.addAll(List.of(recentUser, assistantCall, toolResult, finalAssistant, latestUser));
        ContextManager manager = new ContextManager(config(2600, 300, 100, 0.45, 0.30, 1), deterministicSummarizer());

        List<ModelMessage> request = manager.assemble(transcript, "system", List.of()).messages();

        assertTrue(request.stream().anyMatch(m -> assistantCall.getMessageId().equals(m.getMessageId())));
        assertTrue(request.stream().anyMatch(m -> toolResult.getMessageId().equals(m.getMessageId())));
        assertTrue(request.stream().anyMatch(m -> "recent-final-answer".equals(m.getContent())));
        assertTrue(request.stream().anyMatch(m -> "next exact request".equals(m.getContent())));
    }

    @Test
    void invalidCandidateAndSummarizerFailurePreserveState() throws Exception {
        List<ModelMessage> transcript = longCompletedTurns(4);
        transcript.add(ModelMessage.user("active"));
        String before = fingerprint(transcript);
        CheckpointSummarizer invalid = (previous, messages, covered, digest) -> {
            ContextCheckpoint checkpoint = new ContextCheckpoint();
            checkpoint.setCoveredThroughMessageId(covered);
            checkpoint.setSourceDigest("wrong");
            checkpoint.setGoal("invalid");
            return checkpoint;
        };
        ContextManager invalidManager = new ContextManager(config(2200, 300, 100, 0.4, 0.3, 1), invalid);
        invalidManager.assemble(transcript, "system", List.of());
        assertNull(invalidManager.getCheckpoint());
        assertEquals(before, fingerprint(transcript));

        ContextManager failingManager = new ContextManager(config(2200, 300, 100, 0.4, 0.3, 1),
                (previous, messages, covered, digest) -> { throw new IllegalStateException("boom"); });
        failingManager.assemble(transcript, "system", List.of());
        assertNull(failingManager.getCheckpoint());
        assertEquals(before, fingerprint(transcript));
    }

    @Test
    void repeatedCompactionAdvancesCheckpointAndKeepsPriorFacts() throws Exception {
        List<ModelMessage> transcript = longCompletedTurns(4);
        transcript.add(ModelMessage.user("active-one"));
        ContextManager manager = new ContextManager(config(2300, 300, 100, 0.4, 0.3, 1), deterministicSummarizer());
        ContextCheckpoint first = manager.assemble(transcript, "system", List.of()).checkpoint();
        assertNotNull(first);

        transcript.add(ModelMessage.assistant("active-one-result-" + "z".repeat(1400)));
        transcript.add(ModelMessage.user("active-two"));
        ContextCheckpoint second = manager.assemble(transcript, "system", List.of()).checkpoint();
        assertNotNull(second);
        assertNotEquals(first.getCoveredThroughMessageId(), second.getCoveredThroughMessageId());
        assertTrue(second.getFacts().containsAll(first.getFacts()));
    }

    @Test
    void throwsControlledErrorWhenActiveTurnAloneExceedsBudget() throws Exception {
        List<ModelMessage> transcript = List.of(ModelMessage.user("x".repeat(3000)));
        ContextManager manager = new ContextManager(config(600, 150, 100, 0.7, 0.5, 1), deterministicSummarizer());
        ContextWindowExceededException error = assertThrows(ContextWindowExceededException.class,
                () -> manager.assemble(transcript, "system", List.of()));
        assertTrue(error.getMessage().contains("超过模型输入预算"));
    }

    @Test
    void chatSummarizerDoesNotMutateToolMessages() {
        ModelMessage tool = ModelMessage.tool("{\"result\":\"important\"}", "call-x");
        String role = tool.getRole();
        String content = tool.getContent();
        String summary = new ChatSummarizer().summarize(List.of(tool));
        assertTrue(summary.contains("important"));
        assertEquals(role, tool.getRole());
        assertEquals(content, tool.getContent());
        assertEquals("call-x", tool.getToolCallId());
    }

    @Test
    void legacyCompressorKeepsRecentAssistantAndToolMessages() {
        List<ModelMessage> history = new ArrayList<>();
        history.add(ModelMessage.system("system"));
        history.add(ModelMessage.user("old-" + "x".repeat(800)));
        history.add(ModelMessage.assistant("old-answer-" + "x".repeat(800)));
        ModelMessage call = toolCallingAssistant("call-z");
        history.add(ModelMessage.user("current"));
        history.add(call);
        history.add(ModelMessage.tool("tool-result", "call-z"));
        List<ModelMessage> compressed = new ContextCompressor(500).compress(history);
        assertTrue(compressed.stream().anyMatch(m -> "call-z".equals(m.getToolCallId())));
        assertTrue(compressed.stream().anyMatch(m -> m.getToolCalls() != null && !m.getToolCalls().isEmpty()));
    }

    private CheckpointSummarizer deterministicSummarizer() {
        return (previous, messages, covered, digest) -> {
            ContextCheckpoint checkpoint = previous == null ? new ContextCheckpoint() : previous.copy();
            checkpoint.setCoveredThroughMessageId(covered);
            checkpoint.setSourceDigest(digest);
            checkpoint.setGoal("retain context");
            List<String> facts = new ArrayList<>(checkpoint.getFacts());
            facts.add("covered:" + covered);
            checkpoint.setFacts(facts);
            return checkpoint;
        };
    }

    private HermesConfig config(int window, int output, int safety, double trigger, double target, int recent) throws Exception {
        Path path = tempDir.resolve("config-" + System.nanoTime() + ".yaml");
        Files.writeString(path, """
                model:
                  context_window: %d
                  max_output_tokens: %d
                context:
                  safety_tokens: %d
                  trigger_ratio: %s
                  target_ratio: %s
                  recent_turns: %d
                """.formatted(window, output, safety, trigger, target, recent));
        return HermesConfig.load(path);
    }

    private List<ModelMessage> longCompletedTurns(int count) {
        List<ModelMessage> transcript = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            transcript.add(ModelMessage.user("user-" + i + "-" + "u".repeat(500)));
            transcript.add(ModelMessage.assistant("assistant-" + i + "-" + "a".repeat(500)));
        }
        return transcript;
    }

    private ModelMessage toolCallingAssistant(String... ids) {
        ModelMessage assistant = ModelMessage.assistant(null);
        assistant.setToolCalls(java.util.Arrays.stream(ids).map(id -> {
            ToolCall call = new ToolCall(); call.setId(id);
            Function function = new Function(); function.setName("test_tool"); function.setArguments("{}");
            call.setFunction(function); return call;
        }).toList());
        return assistant;
    }

    private int indexOfId(List<ModelMessage> messages, String id) {
        for (int i = 0; i < messages.size(); i++) if (id.equals(messages.get(i).getMessageId())) return i;
        return -1;
    }

    private String fingerprint(List<ModelMessage> messages) {
        StringBuilder value = new StringBuilder();
        for (ModelMessage message : messages) {
            value.append(message.getMessageId()).append('|').append(message.getRole()).append('|')
                    .append(message.getContent()).append('|').append(message.getToolCallId()).append('|')
                    .append(message.getToolCalls() == null ? 0 : message.getToolCalls().size()).append('\n');
        }
        return value.toString();
    }
}
