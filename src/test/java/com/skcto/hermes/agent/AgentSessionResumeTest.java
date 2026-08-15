package com.skcto.hermes.agent;

import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.Function;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.bean.Session;
import com.skcto.hermes.bean.ToolCall;
import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.manager.SessionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AgentSessionResumeTest {
    @TempDir
    Path tempDir;

    private final List<Agent> openedAgents = new ArrayList<>();

    @AfterEach
    void shutdownAgents() {
        openedAgents.forEach(Agent::shutdownForTest);
    }

    @Test
    void restoresOrdinaryTranscriptAndReplacesPersistedSystemPrompt() throws Exception {
        HermesConfig config = config();
        SessionManager manager = new SessionManager(tempDir);
        Session session = manager.createSession("ordinary");
        ModelMessage user = ModelMessage.user("remember this");
        ModelMessage assistant = ModelMessage.assistant("remembered");
        session.replaceTranscript(List.of(
                ModelMessage.system("obsolete-system"),
                user,
                assistant));
        assertTrue(manager.saveSession(session));

        Agent resumed = open(Agent.resume(config, new SessionManager(tempDir), "ordinary"));
        List<ModelMessage> restored = resumed.getConversationHistorySnapshot();

        assertEquals("system", restored.get(0).getRole());
        assertNotEquals("obsolete-system", restored.get(0).getContent());
        assertEquals(List.of(user.getMessageId(), assistant.getMessageId()),
                restored.subList(1, restored.size()).stream().map(ModelMessage::getMessageId).toList());
    }

    @Test
    void restoresValidCheckpointBeforeNewInput() throws Exception {
        HermesConfig config = config();
        SessionManager manager = new SessionManager(tempDir);
        Session session = manager.createSession("compressed");
        ModelMessage user = ModelMessage.user("long-running goal");
        ModelMessage assistant = ModelMessage.assistant("first milestone done");
        session.replaceTranscript(List.of(user, assistant));
        session.setCheckpoint(checkpoint(assistant.getMessageId()));
        assertTrue(manager.saveSession(session));

        Agent resumed = open(Agent.resume(config, new SessionManager(tempDir), "compressed"));

        assertNotNull(resumed.getCheckpointSnapshot());
        assertEquals(assistant.getMessageId(),
                resumed.getCheckpointSnapshot().getCoveredThroughMessageId());
    }

    @Test
    void restoresToolCallMetadataAndOrdering() throws Exception {
        HermesConfig config = config();
        SessionManager manager = new SessionManager(tempDir);
        Session session = manager.createSession("tools");
        List<ModelMessage> transcript = toolTranscript();
        session.replaceTranscript(transcript);
        session.setCheckpoint(checkpoint(transcript.get(3).getMessageId()));
        assertTrue(manager.saveSession(session));

        Agent resumed = open(Agent.resume(config, new SessionManager(tempDir), "tools"));
        List<ModelMessage> restored = resumed.getConversationHistorySnapshot().subList(1, 5);

        assertEquals(List.of("user", "assistant", "tool", "assistant"),
                restored.stream().map(ModelMessage::getRole).toList());
        assertEquals("call-restore", restored.get(1).getToolCalls().get(0).getId());
        assertEquals("call-restore", restored.get(2).getToolCallId());
        assertNotNull(resumed.getCheckpointSnapshot());
    }

    @Test
    void ignoresInvalidCheckpointWithoutDroppingTranscript() throws Exception {
        HermesConfig config = config();
        SessionManager manager = new SessionManager(tempDir);
        Session session = manager.createSession("invalid-checkpoint");
        ModelMessage user = ModelMessage.user("keep-user");
        ModelMessage assistant = ModelMessage.assistant("keep-assistant");
        session.replaceTranscript(List.of(user, assistant));
        session.setCheckpoint(checkpoint("missing-message-id"));
        assertTrue(manager.saveSession(session));

        Agent resumed = open(Agent.resume(config, new SessionManager(tempDir), "invalid-checkpoint"));
        List<ModelMessage> restored = resumed.getConversationHistorySnapshot();

        assertNull(resumed.getCheckpointSnapshot());
        assertTrue(restored.stream().anyMatch(message -> "keep-user".equals(message.getContent())));
        assertTrue(restored.stream().anyMatch(message -> "keep-assistant".equals(message.getContent())));
    }

    private Agent open(Agent agent) {
        openedAgents.add(agent);
        return agent;
    }

    private HermesConfig config() throws Exception {
        Path configPath = tempDir.resolve("config.yaml");
        Files.writeString(configPath, """
                model:
                  model: test-model
                  base_url: http://127.0.0.1:1/v1
                  api_key: test-key
                  context_window: 8192
                  max_output_tokens: 512
                agent:
                  max_turns: 3
                  gateway_timeout: 1
                """);
        return HermesConfig.load(configPath);
    }

    private ContextCheckpoint checkpoint(String coveredMessageId) {
        ContextCheckpoint checkpoint = new ContextCheckpoint();
        checkpoint.setCoveredThroughMessageId(coveredMessageId);
        checkpoint.setSourceDigest("source-digest");
        checkpoint.setGoal("continue restored goal");
        return checkpoint;
    }

    private List<ModelMessage> toolTranscript() {
        ModelMessage user = ModelMessage.user("use a tool");
        ModelMessage assistantCall = ModelMessage.assistant(null);
        ToolCall call = new ToolCall();
        call.setId("call-restore");
        Function function = new Function();
        function.setName("missing_tool");
        function.setArguments("{}");
        call.setFunction(function);
        assistantCall.setToolCalls(List.of(call));
        ModelMessage tool = ModelMessage.tool("tool-result", "call-restore");
        ModelMessage assistant = ModelMessage.assistant("tool complete");
        return List.of(user, assistantCall, tool, assistant);
    }
}
