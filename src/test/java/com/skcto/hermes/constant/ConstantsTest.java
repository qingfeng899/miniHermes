package com.skcto.hermes.constant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConstantsTest {
    @TempDir
    Path tempDir;

    @Test
    void usesConfiguredHermesHomeAsBaseDirectory() {
        Path configuredHome = tempDir.resolve("configured");

        Path result = Constants.resolveHermesHome(configuredHome.toString(), tempDir.toString());

        assertEquals(configuredHome.resolve(".skhermes").toAbsolutePath().normalize(), result);
    }

    @Test
    void fallsBackToWorkingDirectoryInsteadOfUserHome() {
        Path workingDirectory = tempDir.resolve("project");

        Path result = Constants.resolveHermesHome("  ", workingDirectory.toString());

        assertEquals(workingDirectory.resolve(".skhermes").toAbsolutePath().normalize(), result);
    }
}
