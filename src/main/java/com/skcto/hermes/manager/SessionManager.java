package com.skcto.hermes.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.skcto.hermes.bean.Session;
import com.skcto.hermes.bean.SessionSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * <h2>Session 生命周期门面</h2>
 *
 * <p>向 Agent 提供新建、严格恢复、保存和历史搜索能力，并把底层 SQLite 细节隔离在
 * {@link SqliteSessionStore} 中。活动会话缓存在内存里，但只有 SQLite 中已经提交的
 * Session 才能被严格恢复。</p>
 *
 * <h3>生命周期约束</h3>
 * <ul>
 *   <li>{@link SessionOpenMode#NEW}：同名 Session 已存在时拒绝覆盖；</li>
 *   <li>{@link SessionOpenMode#RESUME}：目标不存在或损坏时明确失败，不偷偷新建；</li>
 *   <li>旧 JSON 仅作为只读迁移源，导入幂等且始终保留原文件；</li>
 *   <li>{@link #getSession(String)} 只为旧调用保留宽松兼容语义，新代码应使用显式模式。</li>
 * </ul>
 */
public class SessionManager {
    private static final Logger logger = LoggerFactory.getLogger(SessionManager.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private final Path sessionsDir;
    private final Path legacySessionsDir;
    private final SqliteSessionStore store;
    private final Map<String, Session> activeSessions = new ConcurrentHashMap<>();

    /**
     * 使用数据目录下的 {@code memory/hermes.db} 创建会话管理器。
     *
     * @param dataDir Hermes 运行数据根目录
     */
    public SessionManager(Path dataDir) {
        this(dataDir, new SqliteSessionStore(dataDir.resolve("memory").resolve("hermes.db")));
    }

    SessionManager(Path dataDir, SqliteSessionStore store) {
        this.sessionsDir = dataDir.resolve("memory").resolve("sessions");
        this.legacySessionsDir = dataDir.resolve("memory").resolve("memory").resolve("sessions");
        this.store = store;
        try {
            Files.createDirectories(sessionsDir);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to create sessions migration directory", e);
        }
        importLegacySessions();
    }

    /**
     * 兼容旧调用的宽松入口：优先加载已有会话，不存在时创建尚未持久化的内存会话。
     *
     * <p>读取失败时也会降级为空会话，因此不适合需要恢复保证的新代码；新入口应调用
     * {@link #openSession(String, SessionOpenMode)}。</p>
     *
     * @param sessionId 会话 ID
     * @return 已有会话或兼容模式创建的内存会话
     */
    public Session getSession(String sessionId) {
        validateSessionId(sessionId);
        Session active = activeSessions.get(sessionId);
        if (active != null) return active;
        try {
            return findSession(sessionId).orElseGet(() -> {
                Session created = new Session(sessionId);
                activeSessions.put(sessionId, created);
                return created;
            });
        } catch (SessionOpenException e) {
            logger.warn("加载 session {} 失败，兼容模式返回未保存的新会话: {}", sessionId, e.getMessage());
            Session created = new Session(sessionId);
            activeSessions.put(sessionId, created);
            return created;
        }
    }

    /**
     * 按显式生命周期模式打开会话。
     *
     * @param sessionId 会话唯一标识
     * @param mode {@link SessionOpenMode#NEW} 或 {@link SessionOpenMode#RESUME}
     * @return 新建或恢复得到的活动 Session
     * @throws SessionOpenException 会话已存在、目标不存在或读取失败
     */
    public Session openSession(String sessionId, SessionOpenMode mode) {
        if (mode == null) throw new IllegalArgumentException("Session open mode is required");
        return switch (mode) {
            case NEW -> createSession(sessionId);
            case RESUME -> resumeSession(sessionId);
        };
    }

    /**
     * 查找并加载已有会话；不存在时返回空值，不创建任何新状态。
     *
     * <p>优先读取活动缓存和 SQLite；若只发现旧 JSON，则尝试事务导入后再返回。</p>
     *
     * @param sessionId 会话 ID
     * @return 已有会话；没有任何持久化记录时返回空值
     * @throws SessionOpenException 存储或旧 JSON 读取失败
     */
    public synchronized Optional<Session> findSession(String sessionId) {
        validateSessionId(sessionId);
        Session active = activeSessions.get(sessionId);
        if (active != null) return Optional.of(active);
        try {
            Optional<Session> stored = store.find(sessionId);
            if (stored.isPresent()) {
                activeSessions.put(sessionId, stored.get());
                return stored;
            }

            Path legacyFile = existingSessionPath(sessionId);
            if (legacyFile == null) return Optional.empty();
            Session migrated = readSession(sessionId, legacyFile);
            if (!store.save(migrated)) {
                throw new IllegalStateException("SQLite migration transaction failed");
            }
            activeSessions.put(sessionId, migrated);
            return Optional.of(migrated);
        } catch (SessionOpenException e) {
            throw e;
        } catch (Exception e) {
            throw new SessionOpenException(
                    SessionOpenException.Reason.LOAD_FAILED,
                    sessionId,
                    "Failed to load session " + sessionId + ": " + e.getMessage(),
                    e);
        }
    }

    /**
     * 创建新的内存会话；SQLite 或待迁移 JSON 中存在同名会话时拒绝创建。
     *
     * @param sessionId 新会话 ID
     * @return 尚未写入 SQLite 的活动 Session
     * @throws SessionOpenException 同 ID 会话已经存在
     */
    public synchronized Session createSession(String sessionId) {
        validateSessionId(sessionId);
        if (activeSessions.containsKey(sessionId)
                || store.exists(sessionId)
                || existingSessionPath(sessionId) != null) {
            throw new SessionOpenException(
                    SessionOpenException.Reason.ALREADY_EXISTS,
                    sessionId,
                    "Session already exists: " + sessionId);
        }
        Session created = new Session(sessionId);
        activeSessions.put(sessionId, created);
        return created;
    }

    /**
     * 严格恢复已有 Session，不存在时不会创建替代会话。
     *
     * @param sessionId 要恢复的会话 ID
     * @return 已持久化或已加载的 Session
     * @throws SessionOpenException 目标不存在或读取失败
     */
    public Session resumeSession(String sessionId) {
        return findSession(sessionId).orElseThrow(() -> new SessionOpenException(
                SessionOpenException.Reason.NOT_FOUND,
                sessionId,
                "Session does not exist: " + sessionId));
    }

    /**
     * 保存完整 Session 聚合，并在成功后刷新活动会话缓存。
     *
     * @param session 要保存的 Session
     * @return SQLite 事务提交成功返回 {@code true}
     */
    public boolean saveSession(Session session) {
        boolean saved = store.save(session);
        if (saved) activeSessions.put(session.id, session);
        return saved;
    }

    /**
     * 搜索已持久化的原始消息，包括已经被 checkpoint 覆盖的历史消息。
     *
     * @param query 搜索文本
     * @param sessionId 可选 Session ID；为空时跨会话搜索
     * @param limit 最大结果数
     * @return 原始消息命中列表
     */
    public List<SessionSearchResult> searchMessages(String query, String sessionId, int limit) {
        if (sessionId != null && !sessionId.isBlank()) validateSessionId(sessionId);
        return store.search(query, sessionId, limit);
    }

    /**
     * 在全部已持久化会话中搜索原始消息。
     *
     * @param query 搜索文本
     * @param limit 最大结果数
     * @return 原始消息搜索结果
     */
    public List<SessionSearchResult> searchMessages(String query, int limit) {
        return searchMessages(query, null, limit);
    }

    Path getSessionsDir() {
        return sessionsDir;
    }

    Path getDatabaseFile() {
        return store.getDatabaseFile();
    }

    /** 扫描两个历史目录，把尚未进入 SQLite 的 JSON Session 幂等导入。 */
    private void importLegacySessions() {
        importDirectory(sessionsDir);
        importDirectory(legacySessionsDir);
    }

    private void importDirectory(Path directory) {
        if (!Files.isDirectory(directory)) return;
        try (Stream<Path> files = Files.list(directory)) {
            files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .forEach(this::importFileIfAbsent);
        } catch (IOException e) {
            logger.warn("Failed to scan legacy session directory {}: {}", directory, e.getMessage());
        }
    }

    /**
     * 导入单个旧 JSON 文件；同 ID 已存在时跳过，成功或失败都不删除源文件。
     */
    private void importFileIfAbsent(Path file) {
        String fileName = file.getFileName().toString();
        String sessionId = fileName.substring(0, fileName.length() - ".json".length());
        if (sessionId.isBlank() || store.exists(sessionId)) return;
        try {
            Session session = readSessionFile(sessionId, file);
            if (store.save(session)) {
                logger.info("Imported legacy JSON session {} into SQLite; source retained at {}", sessionId, file);
            } else {
                logger.warn("Legacy JSON session {} was not imported because the transaction failed", sessionId);
            }
        } catch (Exception e) {
            logger.warn("Skipped unreadable legacy JSON session {} (source retained): {}", file, e.getMessage());
        }
    }

    private Session readSession(String sessionId, Path sessionFile) {
        try {
            return readSessionFile(sessionId, sessionFile);
        } catch (Exception e) {
            throw new SessionOpenException(
                    SessionOpenException.Reason.LOAD_FAILED,
                    sessionId,
                    "Failed to load session " + sessionId + ": " + e.getMessage(),
                    e);
        }
    }

    private Session readSessionFile(String sessionId, Path sessionFile) throws IOException {
        var tree = mapper.readTree(sessionFile.toFile());
        if (!(tree instanceof ObjectNode json)) {
            throw new IOException("Session file root must be a JSON object");
        }
        return Session.fromJson(sessionId, json);
    }

    private Path existingSessionPath(String sessionId) {
        Path current = sessionsDir.resolve(safeSessionId(sessionId) + ".json");
        if (Files.isRegularFile(current)) return current;
        Path legacy = legacySessionsDir.resolve(safeSessionId(sessionId) + ".json");
        return Files.isRegularFile(legacy) ? legacy : null;
    }

    private String safeSessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return "session";
        return sessionId.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private void validateSessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("Session ID must not be blank");
        }
        if (!sessionId.equals(safeSessionId(sessionId))) {
            throw new IllegalArgumentException("Session ID contains unsupported characters: " + sessionId);
        }
    }
}
