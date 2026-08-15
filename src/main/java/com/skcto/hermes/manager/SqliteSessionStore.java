package com.skcto.hermes.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.skcto.hermes.bean.Message;
import com.skcto.hermes.bean.Session;
import com.skcto.hermes.bean.SessionSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * <h2>基于 SQLite 的会话存储</h2>
 *
 * <p>负责持久化完整 {@link Session} 聚合，并为历史消息维护普通表和 FTS5
 * 全文检索投影。该类只处理数据库读写，不决定会话是新建还是恢复；生命周期语义由
 * {@link SessionManager} 统一管理。</p>
 *
 * <h3>数据一致性</h3>
 * <ul>
 *   <li>{@code sessions.payload_json} 是可恢复 Session 的权威快照；</li>
 *   <li>{@code messages} 是按消息粒度展开的可重建投影；</li>
 *   <li>{@code message_search} 是基于 trigram tokenizer 的 FTS5 搜索投影；</li>
 *   <li>三个结构在同一事务中更新，任何一步失败都会整体回滚。</li>
 * </ul>
 *
 * <p>因此，搜索结果可能被重新构建，但绝不能领先或落后于已经提交的 Session 快照。</p>
 */
public class SqliteSessionStore {
    private static final Logger logger = LoggerFactory.getLogger(SqliteSessionStore.class);
    private static final ObjectMapper mapper = new ObjectMapper();
    private static final int SCHEMA_VERSION = 1;

    private final Path databaseFile;

    /**
     * 打开或创建会话数据库，并完成当前版本所需的表和索引初始化。
     *
     * @param databaseFile SQLite 数据库文件路径
     * @throws IllegalStateException 数据库目录、驱动或表结构初始化失败
     */
    public SqliteSessionStore(Path databaseFile) {
        this.databaseFile = databaseFile.toAbsolutePath().normalize();
        initialize();
    }

    /**
     * 判断权威 Session 表中是否已经存在指定会话。
     *
     * @param sessionId 会话唯一标识
     * @return 已持久化时返回 {@code true}
     */
    public boolean exists(String sessionId) {
        String sql = "SELECT 1 FROM sessions WHERE id = ?";
        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, sessionId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        } catch (SQLException e) {
            throw storageFailure("check session existence", e);
        }
    }

    /**
     * 按 ID 读取完整 Session 聚合。
     *
     * <p>只从 {@code payload_json} 反序列化，不使用消息投影拼装会话，避免查询投影
     * 意外成为第二份权威状态。</p>
     *
     * @param sessionId 会话唯一标识
     * @return 命中的 Session；不存在时返回 {@link Optional#empty()}
     * @throws IllegalStateException 数据库读取或 JSON 反序列化失败
     */
    public Optional<Session> find(String sessionId) {
        String sql = "SELECT payload_json FROM sessions WHERE id = ?";
        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, sessionId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return Optional.empty();
                var tree = mapper.readTree(result.getString("payload_json"));
                if (!(tree instanceof ObjectNode json)) {
                    throw new IOException("Persisted session payload must be a JSON object");
                }
                return Optional.of(Session.fromJson(sessionId, json));
            }
        } catch (SQLException | IOException e) {
            throw storageFailure("load session " + sessionId, e);
        }
    }

    /**
     * 在单个事务中保存 Session 快照并重建消息、搜索投影。
     *
     * <p>保存采用“聚合 upsert + 删除旧投影 + 批量插入新投影”的顺序。方法只有在
     * {@link Connection#commit()} 成功后才返回 {@code true}；中途异常会回滚，调用方
     * 可以继续保留上一个已提交的完整 turn。</p>
     *
     * @param session 要持久化的完整会话聚合
     * @return 事务提交成功返回 {@code true}，失败并完成回滚返回 {@code false}
     */
    public boolean save(Session session) {
        String upsertSession = """
                INSERT INTO sessions(id, last_activity, platform, payload_json)
                VALUES(?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    last_activity = excluded.last_activity,
                    platform = excluded.platform,
                    payload_json = excluded.payload_json
                """;
        String deleteMessages = "DELETE FROM messages WHERE session_id = ?";
        String deleteSearch = "DELETE FROM message_search WHERE session_id = ?";
        String insertMessage = """
                INSERT INTO messages(session_id, seq, message_id, role, content, timestamp)
                VALUES(?, ?, ?, ?, ?, ?)
                """;
        String insertSearch = """
                INSERT INTO message_search(content, session_id, message_id, role, timestamp)
                VALUES(?, ?, ?, ?, ?)
                """;

        try (Connection connection = openConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement statement = connection.prepareStatement(upsertSession)) {
                    statement.setString(1, session.id);
                    statement.setLong(2, session.lastActivity);
                    statement.setString(3, session.platform);
                    statement.setString(4, mapper.writeValueAsString(session.toJson()));
                    statement.executeUpdate();
                }
                executeForSession(connection, deleteMessages, session.id);
                executeForSession(connection, deleteSearch, session.id);

                try (PreparedStatement messageStatement = connection.prepareStatement(insertMessage);
                     PreparedStatement searchStatement = connection.prepareStatement(insertSearch)) {
                    for (int index = 0; index < session.messages.size(); index++) {
                        Message message = session.messages.get(index);
                        messageStatement.setString(1, session.id);
                        messageStatement.setInt(2, index);
                        messageStatement.setString(3, message.id());
                        messageStatement.setString(4, message.role());
                        messageStatement.setString(5, message.content());
                        messageStatement.setLong(6, message.timestamp());
                        messageStatement.addBatch();

                        if (message.content() != null && !message.content().isBlank()) {
                            searchStatement.setString(1, message.content());
                            searchStatement.setString(2, session.id);
                            searchStatement.setString(3, message.id());
                            searchStatement.setString(4, message.role());
                            searchStatement.setLong(5, message.timestamp());
                            searchStatement.addBatch();
                        }
                    }
                    messageStatement.executeBatch();
                    searchStatement.executeBatch();
                }
                beforeCommit(connection);
                connection.commit();
                return true;
            } catch (Exception e) {
                rollbackQuietly(connection);
                logger.error("Failed to save session {} transactionally: {}", session.id, e.getMessage());
                return false;
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            logger.error("Failed to open SQLite transaction for session {}: {}", session.id, e.getMessage());
            return false;
        }
    }

    /**
     * 搜索已持久化的原始消息。
     *
     * <p>三字符及以上查询使用 trigram FTS5；更短的查询无法稳定命中 trigram 索引，
     * 因此自动降级为转义后的 {@code LIKE} 子串匹配。结果数量强制限制在 1～20 条。</p>
     *
     * @param query 要搜索的文本片段，不能为空
     * @param sessionId 可选会话 ID；为 {@code null} 或空白时搜索全部会话
     * @param limit 请求的最大结果数
     * @return 按相关度和时间排序的原始消息命中
     */
    public List<SessionSearchResult> search(String query, String sessionId, int limit) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Search query must not be blank");
        }
        int safeLimit = Math.max(1, Math.min(limit, 20));
        return query.codePointCount(0, query.length()) < 3
                ? searchWithLike(query, sessionId, safeLimit)
                : searchWithFts(query, sessionId, safeLimit);
    }

    /**
     * 事务提交前的测试注入点。
     *
     * <p>生产实现不执行任何操作；测试子类可在此抛出异常，用来证明 Session 快照、
     * 消息投影和搜索投影会一起回滚。</p>
     *
     * @param connection 当前尚未提交的事务连接
     * @throws Exception 测试注入的提交前故障
     */
    protected void beforeCommit(Connection connection) throws Exception {
    }

    Path getDatabaseFile() {
        return databaseFile;
    }

    /** 使用 FTS5 短语查询，避免用户输入被解释为 MATCH 运算符。 */
    private List<SessionSearchResult> searchWithFts(String query, String sessionId, int limit) {
        String sessionClause = sessionId == null || sessionId.isBlank() ? "" : " AND session_id = ?";
        String sql = """
                SELECT session_id, message_id, role,
                       highlight(message_search, 0, '[', ']') AS snippet,
                       CAST(timestamp AS INTEGER) AS message_timestamp,
                       bm25(message_search) AS rank
                  FROM message_search
                 WHERE message_search MATCH ?
                """ + sessionClause + " ORDER BY rank ASC, message_timestamp DESC LIMIT ?";
        String phrase = "\"" + query.trim().replace("\"", "\"\"") + "\"";
        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            int parameter = 1;
            statement.setString(parameter++, phrase);
            if (!sessionClause.isEmpty()) statement.setString(parameter++, sessionId);
            statement.setInt(parameter, limit);
            return readSearchResults(statement);
        } catch (SQLException e) {
            throw storageFailure("search sessions", e);
        }
    }

    /** 对不足三个字符的查询执行转义后的字面量子串匹配。 */
    private List<SessionSearchResult> searchWithLike(String query, String sessionId, int limit) {
        String sessionClause = sessionId == null || sessionId.isBlank() ? "" : " AND session_id = ?";
        String sql = """
                SELECT session_id, message_id, role, content AS snippet,
                       timestamp AS message_timestamp, 0.0 AS rank
                  FROM messages
                 WHERE content LIKE ? ESCAPE '\\'
                """ + sessionClause + " ORDER BY message_timestamp DESC LIMIT ?";
        String escaped = query.trim()
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            int parameter = 1;
            statement.setString(parameter++, "%" + escaped + "%");
            if (!sessionClause.isEmpty()) statement.setString(parameter++, sessionId);
            statement.setInt(parameter, limit);
            return readSearchResults(statement);
        } catch (SQLException e) {
            throw storageFailure("search short session query", e);
        }
    }

    private List<SessionSearchResult> readSearchResults(PreparedStatement statement) throws SQLException {
        List<SessionSearchResult> results = new ArrayList<>();
        try (ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                results.add(new SessionSearchResult(
                        rows.getString("session_id"),
                        rows.getString("message_id"),
                        rows.getString("role"),
                        boundedSnippet(rows.getString("snippet")),
                        rows.getLong("message_timestamp"),
                        rows.getDouble("rank")));
            }
        }
        return results;
    }

    private String boundedSnippet(String content) {
        if (content == null || content.length() <= 500) return content;
        return content.substring(0, 500) + "…";
    }

    /** 初始化数据库版本、权威表、消息投影和 trigram FTS5 投影。 */
    private void initialize() {
        try {
            Files.createDirectories(databaseFile.getParent());
            Class.forName("org.sqlite.JDBC");
            try (Connection connection = openConnection(); Statement statement = connection.createStatement()) {
                int version;
                try (ResultSet result = statement.executeQuery("PRAGMA user_version")) {
                    version = result.next() ? result.getInt(1) : 0;
                }
                if (version > SCHEMA_VERSION) {
                    throw new IllegalStateException("Session database schema " + version
                            + " is newer than supported version " + SCHEMA_VERSION);
                }
                statement.execute("PRAGMA journal_mode=WAL");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS sessions(
                            id TEXT PRIMARY KEY,
                            last_activity INTEGER NOT NULL,
                            platform TEXT,
                            payload_json TEXT NOT NULL
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS messages(
                            session_id TEXT NOT NULL,
                            seq INTEGER NOT NULL,
                            message_id TEXT NOT NULL,
                            role TEXT NOT NULL,
                            content TEXT,
                            timestamp INTEGER NOT NULL,
                            PRIMARY KEY(session_id, seq),
                            FOREIGN KEY(session_id) REFERENCES sessions(id) ON DELETE CASCADE
                        )
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_messages_time ON messages(timestamp DESC)");
                statement.execute("""
                        CREATE VIRTUAL TABLE IF NOT EXISTS message_search USING fts5(
                            content,
                            session_id UNINDEXED,
                            message_id UNINDEXED,
                            role UNINDEXED,
                            timestamp UNINDEXED,
                            tokenize='trigram'
                        )
                        """);
                statement.execute("PRAGMA user_version=" + SCHEMA_VERSION);
            }
        } catch (ClassNotFoundException | IOException | SQLException e) {
            throw new IllegalStateException("Failed to initialize SQLite session database at " + databaseFile, e);
        }
    }

    private Connection openConnection() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("PRAGMA busy_timeout=5000");
        }
        return connection;
    }

    private void executeForSession(Connection connection, String sql, String sessionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, sessionId);
            statement.executeUpdate();
        }
    }

    private void rollbackQuietly(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException rollbackError) {
            logger.warn("Failed to roll back SQLite session transaction: {}", rollbackError.getMessage());
        }
    }

    private IllegalStateException storageFailure(String operation, Exception cause) {
        return new IllegalStateException("Failed to " + operation + ": " + cause.getMessage(), cause);
    }
}
