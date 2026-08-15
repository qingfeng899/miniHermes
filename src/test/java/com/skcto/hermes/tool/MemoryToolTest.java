package com.skcto.hermes.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.manager.MemoryManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryToolTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path memoriesDir;

    @Test
    void capacityFailureReturnsActionableStructuredResult() throws Exception {
        MemoryManager manager = new MemoryManager(memoriesDir);
        assertTrue(manager.addMemory(fixedLen("existing-", 1500)).success());

        String response = MemoryTool.saveMemory(Map.of(
                "category", "memory",
                "content", fixedLen("incoming-", 800)), manager);
        JsonNode json = MAPPER.readTree(response);

        assertFalse(json.path("success").asBoolean());
        assertEquals("CAPACITY_EXCEEDED", json.path("status").asText());
        assertEquals("memory", json.path("category").asText());
        assertEquals(2200, json.path("limitChars").asInt());
        assertEquals(1, json.path("currentEntries").size());
        assertTrue(json.path("message").asText().contains("memory_replace"));
        assertTrue(json.path("message").asText().contains("memory_delete"));
    }

    @Test
    void ambiguousDeletionIsReportedWithoutDeletingEntries() throws Exception {
        MemoryManager manager = new MemoryManager(memoriesDir);
        manager.addMemory("shared alpha");
        manager.addMemory("shared beta");

        String response = MemoryTool.deleteMemory(Map.of(
                "category", "memory",
                "substring", "shared"), manager);
        JsonNode json = MAPPER.readTree(response);

        assertFalse(json.path("success").asBoolean());
        assertEquals("AMBIGUOUS_MATCH", json.path("status").asText());
        assertEquals(2, json.path("currentEntries").size());
    }

    private static String fixedLen(String prefix, int targetLength) {
        return prefix + "x".repeat(Math.max(0, targetLength - prefix.length()));
    }
}
