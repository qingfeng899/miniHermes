package com.skcto.hermes.commend;

import com.skcto.hermes.agent.Agent;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.bean.Session;
import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.constant.Constants;
import com.skcto.hermes.manager.SessionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChatCommendTest {
    @TempDir
    Path tempDir;

    private String originalUserDir;
    private PrintStream originalOut;
    private PrintStream originalErr;
    private ByteArrayOutputStream stdout;
    private ByteArrayOutputStream stderr;
    private HermesConfig config;

    @BeforeEach
    void setup() throws Exception {
        originalUserDir = System.getProperty("user.dir");
        originalOut = System.out;
        originalErr = System.err;
        System.setProperty("user.dir", tempDir.toString());
        stdout = new ByteArrayOutputStream();
        stderr = new ByteArrayOutputStream();
        System.setOut(new PrintStream(stdout, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));

        Path configPath = tempDir.resolve("config.yaml");
        Files.writeString(configPath, """
                model:
                  model: test-model
                  base_url: http://127.0.0.1:1/v1
                  api_key: test-key
                  context_window: 8192
                  max_output_tokens: 512
                agent:
                  max_turns: 1
                  gateway_timeout: 1
                """);
        config = HermesConfig.load(configPath);
    }

    @AfterEach
    void restoreProcessState() {
        System.setOut(originalOut);
        System.setErr(originalErr);
        if (originalUserDir == null) {
            System.clearProperty("user.dir");
        } else {
            System.setProperty("user.dir", originalUserDir);
        }
    }

    @Test
    void defaultInvocationCreatesAndPrintsANewSessionId() {
        int exitCode = new CommandLine(new NonInteractiveChatCommend(config)).execute();

        assertEquals(0, exitCode);
        assertTrue(stdout.toString(StandardCharsets.UTF_8).matches("(?s).*Session ID: cli[0-9a-z]+.*"));
    }

    @Test
    void resumeOptionOpensAnExistingSession() {
        SessionManager manager = sessionManager();
        Session session = manager.createSession("existing");
        session.replaceTranscript(List.of(ModelMessage.user("before"), ModelMessage.assistant("after")));
        assertTrue(manager.saveSession(session));

        int exitCode = new CommandLine(new NonInteractiveChatCommend(config))
                .execute("--resume", "existing");

        assertEquals(0, exitCode);
        assertTrue(stdout.toString(StandardCharsets.UTF_8).contains("Session ID: existing"));
    }

    @Test
    void missingResumeTargetReturnsNonZeroWithoutCreatingAFile() {
        int exitCode = new CommandLine(new NonInteractiveChatCommend(config))
                .execute("--resume", "missing");

        assertEquals(1, exitCode);
        assertTrue(stderr.toString(StandardCharsets.UTF_8).contains("Session does not exist: missing"));
        assertFalse(Files.exists(Constants.getHermesHome().resolve("memory/sessions/missing.json")));
    }

    @Test
    void corruptResumeTargetReturnsNonZeroAndPreservesTheFile() throws Exception {
        Path file = Constants.getHermesHome().resolve("memory/sessions/corrupt.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{broken-json");

        int exitCode = new CommandLine(new NonInteractiveChatCommend(config))
                .execute("--resume", "corrupt");

        assertEquals(1, exitCode);
        assertTrue(stderr.toString(StandardCharsets.UTF_8).contains("Failed to load session corrupt"));
        assertEquals("{broken-json", Files.readString(file));
    }

    private SessionManager sessionManager() {
        return new SessionManager(Constants.getHermesHome());
    }

    private static final class NonInteractiveChatCommend extends ChatCommend {
        private final HermesConfig config;

        private NonInteractiveChatCommend(HermesConfig config) {
            this.config = config;
        }

        @Override
        protected HermesConfig loadConfig() {
            return config;
        }

        @Override
        protected void runAgent(Agent agent) {
            // Command startup behavior is under test; do not enter the interactive input loop.
        }
    }
}
