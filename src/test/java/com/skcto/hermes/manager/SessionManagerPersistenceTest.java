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

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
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
    void strictResumeMissingSessionDoesNotCreateAFile() {
        SessionManager manager = new SessionManager(tempDir);

        SessionOpenException error = assertThrows(
                SessionOpenException.class,
                () -> manager.openSession("missing", SessionOpenMode.RESUME));

        assertEquals(SessionOpenException.Reason.NOT_FOUND, error.getReason());
        assertFalse(Files.exists(manager.getSessionsDir().resolve("missing.json")));
        assertTrue(manager.findSession("missing").isEmpty());
    }

    @Test
    void strictCreateRejectsAnExistingSession() {
        SessionManager manager = new SessionManager(tempDir);
        Session created = manager.openSession("duplicate", SessionOpenMode.NEW);
        created.addMessage("user", "existing");
        assertTrue(manager.saveSession(created));

        SessionOpenException error = assertThrows(
                SessionOpenException.class,
                () -> new SessionManager(tempDir).openSession("duplicate", SessionOpenMode.NEW));

        assertEquals(SessionOpenException.Reason.ALREADY_EXISTS, error.getReason());
    }

    @Test
    void strictResumePreservesCorruptSessionFile() throws Exception {
        SessionManager manager = new SessionManager(tempDir);
        Path file = manager.getSessionsDir().resolve("corrupt.json");
        Files.createDirectories(file.getParent());
        String corruptJson = "{not-json";
        Files.writeString(file, corruptJson);

        SessionOpenException error = assertThrows(
                SessionOpenException.class,
                () -> manager.openSession("corrupt", SessionOpenMode.RESUME));

        assertEquals(SessionOpenException.Reason.LOAD_FAILED, error.getReason());
        assertEquals(corruptJson, Files.readString(file));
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

        Session restored = new SessionManager(tempDir).resumeSession("old-location");
        assertEquals("legacy-location", restored.messages.get(0).content());
    }

    @Test
    void failedReplacementKeepsPriorValidSession() {
        SessionManager initial = new SessionManager(tempDir);
        Session original = initial.getSession("safe-write");
        original.addMessage("user", "original");
        assertTrue(initial.saveSession(original));

        SqliteSessionStore failingStore = new SqliteSessionStore(initial.getDatabaseFile()) {
            @Override
            protected void beforeCommit(Connection connection) throws Exception {
                throw new Exception("simulated commit failure");
            }
        };
        SessionManager failing = new SessionManager(tempDir, failingStore);
        Session changed = failing.getSession("safe-write");
        changed.addMessage("assistant", "must-not-replace");
        assertFalse(failing.saveSession(changed));

        Session restored = new SessionManager(tempDir).getSession("safe-write");
        assertEquals(1, restored.messages.size());
        assertEquals("original", restored.messages.get(0).content());
        assertEquals(1, restored.messages.size());
        assertTrue(restored.messages.stream().noneMatch(message -> "must-not-replace".equals(message.content())));
        assertEquals(1, new SessionManager(tempDir)
                .searchMessages("original", "safe-write", 5).size());
        assertTrue(new SessionManager(tempDir)
                .searchMessages("must-not-replace", "safe-write", 5).isEmpty());
    }

    @Test
    void persistsInSQLiteWithoutCreatingNewJsonFiles() {
        SessionManager manager = new SessionManager(tempDir);
        Session session = manager.getSession("sqlite-only");
        session.addMessage("user", "stored in database");

        assertTrue(manager.saveSession(session));
        assertTrue(Files.isRegularFile(manager.getDatabaseFile()));
        assertFalse(Files.exists(manager.getSessionsDir().resolve("sqlite-only.json")));
        assertEquals("stored in database",
                new SessionManager(tempDir).resumeSession("sqlite-only").messages.get(0).content());
    }

    @Test
    void importsJsonIdempotentlyAndRetainsOriginalSource() throws Exception {
        SessionManager first = new SessionManager(tempDir);
        Path source = first.getSessionsDir().resolve("import-once.json");
        String json = """
                {"messages":[{"role":"user","content":"保留迁移源","timestamp":1}],"metadata":{}}
                """;
        Files.writeString(source, json);

        SessionManager imported = new SessionManager(tempDir);
        assertEquals("保留迁移源", imported.resumeSession("import-once").messages.get(0).content());
        assertEquals(json, Files.readString(source));

        SessionManager secondRestart = new SessionManager(tempDir);
        assertEquals(1, secondRestart.resumeSession("import-once").messages.size());
        assertEquals(json, Files.readString(source));
    }

    @Test
    void searchesChineseSubstringsAcrossSessionsAndSupportsFilter() {
        SessionManager manager = new SessionManager(tempDir);
        Session first = manager.getSession("search-a");
        first.addMessage("user", "我们决定使用事务边界保护完整语义");
        assertTrue(manager.saveSession(first));
        Session second = manager.getSession("search-b");
        second.addMessage("assistant", "事务边界也适用于搜索索引");
        assertTrue(manager.saveSession(second));

        var all = manager.searchMessages("事务边界", null, 10);
        assertEquals(2, all.size());
        assertTrue(all.stream().allMatch(result -> result.snippet().contains("[事务边界]")));

        var filtered = manager.searchMessages("事务边界", "search-a", 10);
        assertEquals(1, filtered.size());
        assertEquals("search-a", filtered.get(0).sessionId());
    }

    @Test
    void shortChineseQueryUsesFallbackAndCheckpointCoveredRawMessageRemainsSearchable() {
        SessionManager manager = new SessionManager(tempDir);
        Session session = manager.getSession("covered-search");
        session.addMessage("user", "火星部署密钥在保险柜里");
        session.addMessage("assistant", "收到");
        session.setCheckpoint(checkpoint(session.messages.get(1).id()));
        assertTrue(manager.saveSession(session));

        var matches = new SessionManager(tempDir).searchMessages("火星", 5);
        assertEquals(1, matches.size());
        assertEquals("火星部署密钥在保险柜里", matches.get(0).snippet());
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
