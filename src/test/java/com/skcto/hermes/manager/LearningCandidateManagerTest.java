package com.skcto.hermes.manager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LearningCandidateManagerTest {
    @TempDir
    Path tempDir;

    @Test
    void stagesAuditableCandidateWithoutPromotingIt() {
        LearningCandidateManager manager = manager();
        String id = manager.stage("memory", "用户明确偏好 Java 21", "session-a", List.of("m1", "m2"));

        var pending = manager.listPending(10);
        assertEquals(1, pending.size());
        assertEquals(id, pending.get(0).id());
        assertEquals("MEMORY", pending.get(0).kind());
        assertEquals(List.of("m1", "m2"), pending.get(0).evidenceMessageIds());
        assertEquals("PENDING", pending.get(0).status());
    }

    @Test
    void repeatedEvidenceIncreasesOccurrenceInsteadOfDuplicatingCandidate() {
        LearningCandidateManager manager = manager();
        String first = manager.stage("SKILL", "一套足够详细且可复用的排错流程", "session-a", List.of("m1"));
        String second = manager.stage("skill", "一套足够详细且可复用的排错流程", "session-b", List.of("m9"));

        var pending = manager.listPending(10);
        assertEquals(first, second);
        assertEquals(1, pending.size());
        assertEquals(2, pending.get(0).occurrenceCount());
    }

    @Test
    void rejectsUnknownCandidateKind() {
        assertThrows(IllegalArgumentException.class,
                () -> manager().stage("prompt", "unsafe mutation", "session-a", List.of()));
    }

    private LearningCandidateManager manager() {
        return new LearningCandidateManager(tempDir.resolve("memory").resolve("hermes.db"));
    }
}
