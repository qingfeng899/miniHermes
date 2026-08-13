package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.bean.Session;
import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.manager.SessionManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ContextRestartTest {
    @TempDir Path tempDir;

    @Test
    void restoresFullTranscriptAndCheckpointAfterMultipleCompressionCycles() throws Exception {
        HermesConfig config = config();
        CheckpointSummarizer summarizer = (previous, messages, covered, digest) -> {
            ContextCheckpoint candidate = previous == null ? new ContextCheckpoint() : previous.copy();
            candidate.setGoal("restart-safe");
            candidate.setCoveredThroughMessageId(covered);
            candidate.setSourceDigest(digest);
            List<String> facts = new ArrayList<>(candidate.getFacts());
            facts.add(covered);
            candidate.setFacts(facts);
            return candidate;
        };
        List<ModelMessage> transcript = completedTurns(5);
        transcript.add(ModelMessage.user("active-one"));
        ContextManager firstManager = new ContextManager(config, summarizer);
        firstManager.assemble(transcript, "system", List.of());
        transcript.add(ModelMessage.assistant("active-result-" + "x".repeat(1200)));
        transcript.add(ModelMessage.user("active-two"));
        ContextCheckpoint beforeRestart = firstManager.assemble(transcript, "system", List.of()).checkpoint();
        assertNotNull(beforeRestart);

        SessionManager sessionManager = new SessionManager(tempDir);
        Session session = sessionManager.getSession("restart");
        session.replaceTranscript(transcript);
        session.setCheckpoint(beforeRestart);
        assertTrue(sessionManager.saveSession(session));

        Session restored = new SessionManager(tempDir).getSession("restart");
        ContextManager restartedManager = new ContextManager(config, summarizer);
        restartedManager.setCheckpoint(restored.getCheckpoint());
        ContextAssemblyResult result = restartedManager.assemble(restored.getTranscript(), "system", List.of());

        assertEquals(transcript.size(), restored.getTranscript().size());
        assertEquals(beforeRestart.getCoveredThroughMessageId(), result.checkpoint().getCoveredThroughMessageId());
        assertTrue(result.messages().stream().anyMatch(m -> "active-two".equals(m.getContent())));
    }

    private HermesConfig config() throws Exception {
        Path path = tempDir.resolve("restart-config.yaml");
        Files.writeString(path, """
                model:
                  context_window: 2600
                  max_output_tokens: 300
                context:
                  safety_tokens: 100
                  trigger_ratio: 0.4
                  target_ratio: 0.3
                  recent_turns: 1
                """);
        return HermesConfig.load(path);
    }

    private List<ModelMessage> completedTurns(int count) {
        List<ModelMessage> transcript = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            transcript.add(ModelMessage.user("user-" + i + "-" + "u".repeat(450)));
            transcript.add(ModelMessage.assistant("assistant-" + i + "-" + "a".repeat(450)));
        }
        return transcript;
    }
}
