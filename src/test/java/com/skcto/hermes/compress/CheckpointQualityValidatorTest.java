package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.ModelMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckpointQualityValidatorTest {
    private final CriticalArtifactExtractor extractor = new CriticalArtifactExtractor();
    private final CheckpointQualityValidator validator = new CheckpointQualityValidator();

    @Test
    void deterministicallyExtractsAndDeduplicatesExactArtifacts() {
        ContextCheckpoint previous = checkpoint();
        previous.setCriticalArtifacts(List.of("v1.2.3"));
        List<ModelMessage> messages = List.of(ModelMessage.user(
                "把 C:\\work\\demo\\config.yaml 与 /opt/hermes/config.yaml 升级到 v1.2.3，参考 https://example.com/a?q=1。"));

        List<String> artifacts = extractor.extract(previous, messages);

        assertEquals(4, artifacts.size());
        assertTrue(artifacts.contains("v1.2.3"));
        assertTrue(artifacts.contains("C:\\work\\demo\\config.yaml"));
        assertTrue(artifacts.contains("/opt/hermes/config.yaml"));
        assertTrue(artifacts.contains("https://example.com/a?q=1"));
    }

    @Test
    void rejectsCandidateThatDropsExactEvidence() {
        List<ModelMessage> source = List.of(ModelMessage.user("部署文件是 /srv/hermes/config.yaml"));
        ContextCheckpoint candidate = checkpoint();

        assertFalse(validator.isAcceptable(candidate, null, source));

        candidate.setCriticalArtifacts(List.of("/srv/hermes/config.yaml"));
        assertTrue(validator.isAcceptable(candidate, null, source));
    }

    @Test
    void rejectsBlankAndDuplicateSemanticItems() {
        ContextCheckpoint candidate = checkpoint();
        candidate.setFacts(List.of("same", "same"));
        assertFalse(validator.isAcceptable(candidate, null, List.of()));

        candidate.setFacts(List.of(""));
        assertFalse(validator.isAcceptable(candidate, null, List.of()));
    }

    private ContextCheckpoint checkpoint() {
        ContextCheckpoint checkpoint = new ContextCheckpoint();
        checkpoint.setGoal("完成可靠的上下文压缩");
        return checkpoint;
    }
}
