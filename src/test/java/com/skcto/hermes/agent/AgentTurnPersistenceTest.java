package com.skcto.hermes.agent;

import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.bean.Session;
import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.manager.SessionManager;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

class AgentTurnPersistenceTest {
    @TempDir
    Path tempDir;

    private final List<Agent> openedAgents = new ArrayList<>();
    private final List<String> requestBodies = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @AfterEach
    void cleanup() {
        openedAgents.forEach(Agent::shutdownForTest);
        if (server != null) server.stop(0);
    }

    @Test
    void persistsTheEntireToolBundleOnlyAfterFinalAssistantResponse() throws Exception {
        int port = startServer(
                completionWithToolCall("call-1", "missing_tool", "{}"),
                completionWithText("done"));
        SessionManager manager = new SessionManager(tempDir);
        Agent agent = open(Agent.startNew(config(port, 3, 32768), manager, "complete-tool-turn"));

        assertEquals("done", agent.processUserMessage("use tool"));

        Session restored = new SessionManager(tempDir).resumeSession("complete-tool-turn");
        List<ModelMessage> transcript = restored.getTranscript();
        assertEquals(List.of("system", "user", "assistant", "tool", "assistant"),
                transcript.stream().map(ModelMessage::getRole).toList());
        assertEquals("call-1", transcript.get(2).getToolCalls().get(0).getId());
        assertEquals("call-1", transcript.get(3).getToolCallId());
        assertEquals("done", transcript.get(4).getContent());
    }

    @Test
    void maxToolRoundsRollsBackTheIncompleteTurn() throws Exception {
        int port = startServer(completionWithToolCall("call-loop", "missing_tool", "{}"));
        SessionManager manager = new SessionManager(tempDir);
        Agent agent = open(Agent.startNew(config(port, 1, 32768), manager, "max-rounds"));

        assertNull(agent.processUserMessage("never finishes"));

        Session restored = new SessionManager(tempDir).resumeSession("max-rounds");
        assertEquals(List.of("system"), restored.getTranscript().stream().map(ModelMessage::getRole).toList());
    }

    @Test
    void contextBudgetFailureRollsBackTheNewUserMessage() throws Exception {
        SessionManager manager = new SessionManager(tempDir);
        Agent agent = open(Agent.startNew(config(1, 1, 128), manager, "budget-failure"));

        String result = agent.processUserMessage("cannot fit");

        assertTrue(result.startsWith("Unable to continue because the model context budget was exceeded:"));
        Session restored = new SessionManager(tempDir).resumeSession("budget-failure");
        assertEquals(List.of("system"), restored.getTranscript().stream().map(ModelMessage::getRole).toList());
    }

    @Test
    void firstRequestAfterResumeUsesTheRestoredCheckpointAndNewMessage() throws Exception {
        int port = startServer(completionWithText("continued"));
        SessionManager seedManager = new SessionManager(tempDir);
        Session session = seedManager.createSession("resumed-request");
        ModelMessage oldUser = ModelMessage.user("historical request");
        ModelMessage oldAssistant = ModelMessage.assistant("historical response");
        session.replaceTranscript(List.of(oldUser, oldAssistant));
        ContextCheckpoint checkpoint = new ContextCheckpoint();
        checkpoint.setCoveredThroughMessageId(oldAssistant.getMessageId());
        checkpoint.setSourceDigest("resume-source");
        checkpoint.setGoal("restored checkpoint goal");
        session.setCheckpoint(checkpoint);
        assertTrue(seedManager.saveSession(session));
        Agent agent = open(Agent.resume(
                config(port, 3, 32768),
                new SessionManager(tempDir),
                "resumed-request"));

        assertEquals("continued", agent.processUserMessage("new request"));

        assertEquals(1, requestBodies.size());
        String request = requestBodies.get(0);
        assertTrue(request.contains("restored checkpoint goal"));
        assertTrue(request.contains("new request"));
        assertFalse(request.contains("historical request"));
    }

    private Agent open(Agent agent) {
        openedAgents.add(agent);
        return agent;
    }

    private HermesConfig config(int port, int maxTurns, int contextWindow) throws Exception {
        Path configPath = tempDir.resolve("config-" + port + "-" + maxTurns + "-" + contextWindow + ".yaml");
        Files.writeString(configPath, """
                model:
                  model: test-model
                  base_url: http://127.0.0.1:%d/v1
                  api_key: test-key
                  context_window: %d
                  max_output_tokens: 64
                agent:
                  max_turns: %d
                  gateway_timeout: 2
                context:
                  safety_tokens: 16
                """.formatted(port, contextWindow, maxTurns));
        return HermesConfig.load(configPath);
    }

    private int startServer(String... responses) throws IOException {
        Deque<String> queue = new ArrayDeque<>(List.of(responses));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> respond(exchange, queue.removeFirst()));
        server.start();
        return server.getAddress().getPort();
    }

    private void respond(HttpExchange exchange, String response) throws IOException {
        requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private String completionWithText(String content) {
        return """
                {"choices":[{"message":{"role":"assistant","content":"%s"},"finish_reason":"stop"}],
                 "usage":{"prompt_tokens":10,"completion_tokens":2,"total_tokens":12}}
                """.formatted(content);
    }

    private String completionWithToolCall(String callId, String toolName, String arguments) {
        String escapedArguments = arguments.replace("\\", "\\\\").replace("\"", "\\\"");
        return """
                {"choices":[{"message":{"role":"assistant","content":null,
                  "tool_calls":[{"id":"%s","type":"function","function":{"name":"%s","arguments":"%s"}}]},
                  "finish_reason":"tool_calls"}],
                 "usage":{"prompt_tokens":10,"completion_tokens":2,"total_tokens":12}}
                """.formatted(callId, toolName, escapedArguments);
    }
}
