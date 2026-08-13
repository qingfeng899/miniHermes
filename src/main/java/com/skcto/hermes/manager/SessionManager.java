package com.skcto.hermes.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.skcto.hermes.bean.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Loads and atomically saves local conversation sessions. */
public class SessionManager {
    private static final Logger logger = LoggerFactory.getLogger(SessionManager.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private final Path sessionsDir;
    private final Path legacySessionsDir;
    private final Map<String, Session> activeSessions = new ConcurrentHashMap<>();

    public SessionManager(Path dataDir) {
        this.sessionsDir = dataDir.resolve("memory").resolve("sessions");
        this.legacySessionsDir = dataDir.resolve("memory").resolve("memory").resolve("sessions");
        try {
            Files.createDirectories(sessionsDir);
        } catch (IOException e) {
            logger.error("Failed to create sessions directory: {}", e.getMessage());
        }
    }

    public Session getSession(String sessionId) {
        return activeSessions.computeIfAbsent(sessionId, id -> {
            try {
                return loadSession(id);
            } catch (IOException e) {
                logger.warn("磁盘加载session失败 {}", e.getMessage());
                return new Session(id);
            }
        });
    }

    private Session loadSession(String sessionId) throws IOException {
        Path sessionFile = sessionPath(sessionId);
        if (!Files.isRegularFile(sessionFile)) {
            Path legacyFile = legacySessionsDir.resolve(safeSessionId(sessionId) + ".json");
            if (Files.isRegularFile(legacyFile)) {
                sessionFile = legacyFile;
            }
        }
        if (Files.isRegularFile(sessionFile)) {
            ObjectNode json = (ObjectNode) mapper.readTree(sessionFile.toFile());
            return Session.fromJson(sessionId, json);
        }
        return new Session(sessionId);
    }

    public boolean saveSession(Session session) {
        Path sessionFile = sessionPath(session.id);
        Path tempFile = null;
        try {
            Files.createDirectories(sessionsDir);
            tempFile = Files.createTempFile(sessionsDir, safeSessionId(session.id) + "-", ".tmp");
            mapper.writerWithDefaultPrettyPrinter().writeValue(tempFile.toFile(), session.toJson());
            replaceSessionFile(tempFile, sessionFile);
            return true;
        } catch (IOException e) {
            logger.error("Failed to save session {}: {}", session.id, e.getMessage());
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException cleanupError) {
                    logger.debug("Failed to clean temporary session file: {}", cleanupError.getMessage());
                }
            }
            return false;
        }
    }

    protected void replaceSessionFile(Path tempFile, Path sessionFile) throws IOException {
        try {
            Files.move(tempFile, sessionFile,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempFile, sessionFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    Path getSessionsDir() {
        return sessionsDir;
    }

    private Path sessionPath(String sessionId) {
        return sessionsDir.resolve(safeSessionId(sessionId) + ".json");
    }

    private String safeSessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return "session";
        return sessionId.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
