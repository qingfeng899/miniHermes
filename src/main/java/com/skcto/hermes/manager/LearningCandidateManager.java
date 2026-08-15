package com.skcto.hermes.manager;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.LearningCandidate;
import com.skcto.hermes.constant.Constants;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * <h2>待审核学习候选管理器</h2>
 *
 * <p>把 {@code KnowledgeExtractor} 生成的记忆或技能提案写入 SQLite，但不提供任何
 * 自动批准或自动生效入口。该边界用于保证“生成候选”和“改变 Agent 行为”不是同一个动作。</p>
 *
 * <p>候选使用“类型 + 规范化内容”的 SHA-256 指纹去重。相同提案再次出现时不会创建
 * 新记录，而是累加 {@code occurrence_count} 并刷新 {@code last_seen_at}，供后续人工审核
 * 或离线评测排序使用。</p>
 */
public class LearningCandidateManager {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final Path databaseFile;

    /** 使用 Hermes 默认 SQLite 数据库创建候选管理器。 */
    public LearningCandidateManager() {
        this(Constants.getHermesHome().resolve("memory").resolve("hermes.db"));
    }

    /**
     * 使用指定 SQLite 文件创建候选管理器，主要用于测试和自定义数据目录。
     *
     * @param databaseFile SQLite 数据库文件
     */
    public LearningCandidateManager(Path databaseFile) {
        this.databaseFile = databaseFile.toAbsolutePath().normalize();
        initialize();
    }

    /**
     * 登记一条默认状态为 {@code PENDING} 的学习候选。
     *
     * <p>相同类型和内容会命中唯一指纹：数据库只累加出现次数，并返回原候选 ID。
     * 当前来源 Session 和证据消息用于审计，不代表候选已经被验证或允许进入运行时。</p>
     *
     * @param kind 候选类型，仅允许 {@code MEMORY} 或 {@code SKILL}
     * @param content 候选正文，首尾空白会被移除
     * @param sourceSessionId 产生候选的 Session ID
     * @param evidenceMessageIds 支撑该候选的原始消息 ID，可为空列表
     * @return 新建候选或已有同指纹候选的稳定 ID
     * @throws IllegalArgumentException 类型、内容或来源 Session 非法
     * @throws IllegalStateException 序列化或数据库写入失败
     */
    public String stage(String kind, String content, String sourceSessionId, List<String> evidenceMessageIds) {
        String normalizedKind = normalizeKind(kind);
        String normalizedContent = content == null ? "" : content.trim();
        if (normalizedContent.isBlank()) throw new IllegalArgumentException("Candidate content must not be blank");
        if (sourceSessionId == null || sourceSessionId.isBlank()) {
            throw new IllegalArgumentException("Candidate source session must not be blank");
        }
        String fingerprint = sha256(normalizedKind + "\n" + normalizedContent);
        String id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        String evidenceJson;
        try {
            evidenceJson = MAPPER.writeValueAsString(evidenceMessageIds == null ? List.of() : evidenceMessageIds);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize candidate evidence", e);
        }
        String sql = """
                INSERT INTO learning_candidates(
                    id, kind, content, source_session_id, evidence_message_ids_json,
                    fingerprint, status, occurrence_count, created_at, last_seen_at)
                VALUES(?, ?, ?, ?, ?, ?, 'PENDING', 1, ?, ?)
                ON CONFLICT(fingerprint) DO UPDATE SET
                    occurrence_count = learning_candidates.occurrence_count + 1,
                    last_seen_at = excluded.last_seen_at
                """;
        try (Connection connection = openConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            statement.setString(2, normalizedKind);
            statement.setString(3, normalizedContent);
            statement.setString(4, sourceSessionId);
            statement.setString(5, evidenceJson);
            statement.setString(6, fingerprint);
            statement.setLong(7, now);
            statement.setLong(8, now);
            statement.executeUpdate();
            try (PreparedStatement lookup = connection.prepareStatement(
                    "SELECT id FROM learning_candidates WHERE fingerprint = ?")) {
                lookup.setString(1, fingerprint);
                try (ResultSet result = lookup.executeQuery()) {
                    if (result.next()) return result.getString(1);
                }
            }
            throw new IllegalStateException("Staged candidate could not be read back");
        } catch (Exception e) {
            throw new IllegalStateException("Failed to stage learning candidate: " + e.getMessage(), e);
        }
    }

    /**
     * 获取等待审核的候选，优先返回重复出现次数更多且最近再次出现的记录。
     *
     * @param limit 请求数量，实际会限制在 1～100
     * @return 按 {@code occurrence_count DESC, last_seen_at DESC} 排序的候选
     */
    public List<LearningCandidate> listPending(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        String sql = """
                SELECT id, kind, content, source_session_id, evidence_message_ids_json,
                       status, occurrence_count, created_at, last_seen_at
                  FROM learning_candidates
                 WHERE status = 'PENDING'
                 ORDER BY occurrence_count DESC, last_seen_at DESC
                 LIMIT ?
                """;
        try (Connection connection = openConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, safeLimit);
            List<LearningCandidate> candidates = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    List<String> evidence = MAPPER.readValue(
                            rows.getString("evidence_message_ids_json"), new TypeReference<>() {});
                    candidates.add(new LearningCandidate(
                            rows.getString("id"), rows.getString("kind"), rows.getString("content"),
                            rows.getString("source_session_id"), evidence, rows.getString("status"),
                            rows.getInt("occurrence_count"), rows.getLong("created_at"),
                            rows.getLong("last_seen_at")));
                }
            }
            return candidates;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to list learning candidates: " + e.getMessage(), e);
        }
    }

    /** 初始化候选表及面向审核队列的复合索引。 */
    private void initialize() {
        try {
            Files.createDirectories(databaseFile.getParent());
            Class.forName("org.sqlite.JDBC");
            try (Connection connection = openConnection(); Statement statement = connection.createStatement()) {
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS learning_candidates(
                            id TEXT PRIMARY KEY,
                            kind TEXT NOT NULL CHECK(kind IN ('MEMORY', 'SKILL')),
                            content TEXT NOT NULL,
                            source_session_id TEXT NOT NULL,
                            evidence_message_ids_json TEXT NOT NULL,
                            fingerprint TEXT NOT NULL UNIQUE,
                            status TEXT NOT NULL CHECK(status IN ('PENDING', 'APPROVED', 'REJECTED')),
                            occurrence_count INTEGER NOT NULL,
                            created_at INTEGER NOT NULL,
                            last_seen_at INTEGER NOT NULL
                        )
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_learning_candidates_review "
                        + "ON learning_candidates(status, occurrence_count DESC, last_seen_at DESC)");
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize learning candidate store", e);
        }
    }

    private Connection openConnection() throws Exception {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout=5000");
        }
        return connection;
    }

    private String normalizeKind(String kind) {
        String normalized = kind == null ? "" : kind.trim().toUpperCase(Locale.ROOT);
        if (!"MEMORY".equals(normalized) && !"SKILL".equals(normalized)) {
            throw new IllegalArgumentException("Candidate kind must be MEMORY or SKILL");
        }
        return normalized;
    }

    /** 生成稳定内容指纹，用于幂等登记而不是安全签名。 */
    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
