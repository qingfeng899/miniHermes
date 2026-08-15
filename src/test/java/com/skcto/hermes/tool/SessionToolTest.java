package com.skcto.hermes.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.Session;
import com.skcto.hermes.manager.SessionManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionToolTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void registryExposesSessionSearch() {
        assertTrue(ToolRegistry.getInstance().getAllToolNames().contains("session_search"));
    }

    @Test
    void toolReturnsStructuredMatches() throws Exception {
        SessionManager manager = new SessionManager(tempDir);
        Session session = manager.getSession("tool-search");
        session.addMessage("user", "架构评审选择 SQLite FTS5");
        assertTrue(manager.saveSession(session));

        String response = SessionTool.execute(Map.of(
                "query", "SQLite",
                "session_id", "tool-search",
                "limit", 3), manager);
        JsonNode json = MAPPER.readTree(response);

        assertEquals(1, json.path("count").asInt());
        assertEquals("tool-search", json.path("results").get(0).path("sessionId").asText());
        assertTrue(json.path("results").get(0).path("snippet").asText().contains("[SQLite]"));
    }
}
