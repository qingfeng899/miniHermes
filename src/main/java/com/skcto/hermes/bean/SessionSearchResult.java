package com.skcto.hermes.bean;

/**
 * 本地会话搜索命中的一条原始对话消息。
 *
 * @param sessionId 消息所属 Session
 * @param messageId 原始消息的稳定 ID
 * @param role 消息角色，如 {@code user}、{@code assistant} 或 {@code tool}
 * @param snippet 限长后的命中片段；FTS 查询会用方括号标记命中文本
 * @param timestamp 原始消息时间戳（毫秒）
 * @param score FTS5 BM25 排名值；短查询降级为 LIKE 时固定为 {@code 0.0}
 */
public record SessionSearchResult(
        String sessionId,
        String messageId,
        String role,
        String snippet,
        long timestamp,
        double score) {
}
