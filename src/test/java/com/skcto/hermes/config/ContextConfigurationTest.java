package com.skcto.hermes.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ContextConfigurationTest {
    @TempDir
    Path tempDir;

    @Test
    void createsSafeContextDefaults() throws Exception {
        HermesConfig config = HermesConfig.load(tempDir.resolve("config.yaml"));

        assertEquals(32768, config.getContextWindow());
        assertEquals(4096, config.getMaxOutputTokens());
        assertEquals(0.75, config.getContextTriggerRatio());
        assertEquals(0.55, config.getContextTargetRatio());
        assertEquals(6, config.getRecentTurns());
        assertEquals(1024, config.getContextSafetyTokens());
    }

    @Test
    void readsSeparateContextAndOutputSettings() throws Exception {
        Path path = tempDir.resolve("custom.yaml");
        Files.writeString(path, """
                model:
                  model: test
                  context_window: 16000
                  max_output_tokens: 1200
                context:
                  trigger_ratio: 0.7
                  target_ratio: 0.4
                  recent_turns: 3
                  safety_tokens: 700
                """);
        HermesConfig config = HermesConfig.load(path);

        assertEquals(16000, config.getContextWindow());
        assertEquals(1200, config.getMaxOutputTokens());
        assertEquals(0.7, config.getContextTriggerRatio());
        assertEquals(0.4, config.getContextTargetRatio());
        assertEquals(3, config.getRecentTurns());
        assertEquals(700, config.getContextSafetyTokens());
    }

    @Test
    void fallsBackForInvalidValues() throws Exception {
        Path path = tempDir.resolve("invalid.yaml");
        Files.writeString(path, """
                model:
                  context_window: -1
                  max_output_tokens: 0
                context:
                  trigger_ratio: 2
                  target_ratio: 0.9
                  recent_turns: -2
                  safety_tokens: 0
                """);
        HermesConfig config = HermesConfig.load(path);

        assertEquals(32768, config.getContextWindow());
        assertEquals(4096, config.getMaxOutputTokens());
        assertEquals(0.75, config.getContextTriggerRatio());
        assertEquals(0.55, config.getContextTargetRatio());
        assertEquals(6, config.getRecentTurns());
        assertEquals(1024, config.getContextSafetyTokens());
    }

    @Test
    void treatsLegacyMaxTokensAsOutputOnly() throws Exception {
        Path path = tempDir.resolve("legacy.yaml");
        Files.writeString(path, """
                model:
                  max_tokens: 777
                """);
        HermesConfig config = HermesConfig.load(path);

        assertEquals(777, config.getMaxOutputTokens());
        assertEquals(777, config.getMaxTokens());
        assertEquals(32768, config.getContextWindow());
    }
}
