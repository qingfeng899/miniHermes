package com.skcto.hermes.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.Function;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.bean.Session;
import com.skcto.hermes.bean.ToolCall;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SessionManagerPersistenceTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void roundTripsProtocolCompleteTranscriptAndCheckpoint() {
        SessionManager manager = new SessionManager(tempDir);
        Session session = manager.getSession("round-trip");
        List<ModelMessage> transcript = toolTranscript();
        ContextCheckpoint checkpoint = checkpoint(transcript.get(0).getMessageId());
        session.replaceTranscript(transcript);
        session.setCheckpoint(checkpoint);

        assertTrue(manager.saveSession(session));
        Session restored = new SessionManager(tempDir).getSession("round-trip");
        List<ModelMessage> messages = restored.getTranscript();

        assertEquals(4, messages.size());
        assertEquals(transcript.get(1).getMessageId(), messages.get(1).getMessageId());
        assertEquals("call-1", messages.get(1).getToolCalls().get(0).getId());
        assertEquals("call-1", messages.get(2).getToolCallId());
        assertEquals(checkpoint.getSourceDigest(), restored.getCheckpoint().getSourceDigest());
    }

    @Test
    void migratesLegacyMessagesWithStableOrderedIds() throws Exception {
        SessionManager manager = new SessionManager(tempDir);
        Path file = manager.getSessionsDir().resolve("legacy.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                {"lastActivity":1,"messages":[
                  {"role":"user","content":"one","timestamp":10},
                  {"role":"assistant","content":"two","timestamp":20}
                ],"metadata":{}}
                """);

        Session restored = new SessionManager(tempDir).getSession("legacy");
        assertEquals("legacy-000000", restored.messages.get(0).id());
        assertEquals("legacy-000001", restored.messages.get(1).id());
        assertEquals("two", restored.messages.get(1).content());
    }

    @Test
    void loadsSessionsFromTheLegacyDoubleMemoryDirectory() throws Exception {
        Path legacyDir = tempDir.resolve("memory").resolve("memory").resolve("sessions");
        Files.createDirectories(legacyDir);
        Files.writeString(legacyDir.resolve("old-location.json"), """
                {"messages":[{"role":"user","content":"legacy-location","timestamp":1}],"metadata":{}}
                """);

        Session restored = new SessionManager(tempDir).getSession("old-location");
        assertEquals("legacy-location", restored.messages.get(0).content());
    }

    @Test
    void failedReplacementKeepsPriorValidSession() {
        SessionManager initial = new SessionManager(tempDir);
        Session original = initial.getSession("safe-write");
        original.addMessage("user", "original");
        assertTrue(initial.saveSession(original));

        SessionManager failing = new SessionManager(tempDir) {
            @Override
            protected void replaceSessionFile(Path tempFile, Path sessionFile) throws IOException {
                throw new IOException("simulated replacement failure");
            }
        };
        Session changed = failing.getSession("safe-write");
        changed.addMessage("assistant", "must-not-replace");
        assertFalse(failing.saveSession(changed));

        Session restored = new SessionManager(tempDir).getSession("safe-write");
        assertEquals(1, restored.messages.size());
        assertEquals("original", restored.messages.get(0).content());
    }

    @Test
    void compressionCheckpointNeverReplacesTranscript() {
        SessionManager manager = new SessionManager(tempDir);
        Session session = manager.getSession("compressed");
        List<ModelMessage> transcript = toolTranscript();
        session.replaceTranscript(transcript);
        session.setCheckpoint(checkpoint(transcript.get(2).getMessageId()));
        assertTrue(manager.saveSession(session));

        Session restored = new SessionManager(tempDir).getSession("compressed");
        assertEquals(transcript.size(), restored.getTranscript().size());
        assertNotNull(restored.getCheckpoint());
    }

    private List<ModelMessage> toolTranscript() {
        ModelMessage user = ModelMessage.user("find file");
        ModelMessage assistantCall = ModelMessage.assistant(null);
        ToolCall call = new ToolCall();
        call.setId("call-1");
        Function function = new Function();
        function.setName("file_read");
        function.setArguments("{\"path\":\"a.txt\"}");
        call.setFunction(function);
        assistantCall.setToolCalls(List.of(call));
        ModelMessage tool = ModelMessage.tool("result", "call-1");
        ModelMessage assistant = ModelMessage.assistant("done");
        return List.of(user, assistantCall, tool, assistant);
    }

    private ContextCheckpoint checkpoint(String coveredId) {
        ContextCheckpoint checkpoint = new ContextCheckpoint();
        checkpoint.setCoveredThroughMessageId(coveredId);
        checkpoint.setSourceDigest("digest");
        checkpoint.setGoal("keep transcript");
        return checkpoint;
    }
}
