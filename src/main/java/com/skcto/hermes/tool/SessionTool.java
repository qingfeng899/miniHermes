package com.skcto.hermes.tool;

import com.skcto.hermes.bean.ToolEntry;
import com.skcto.hermes.constant.Constants;
import com.skcto.hermes.manager.SessionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * <h2>历史会话搜索工具</h2>
 *
 * <p>把 {@link SessionManager#searchMessages(String, String, int)} 注册为
 * {@code session_search} Function Calling 工具。当 checkpoint 没有保留某个精确细节时，
 * 模型可以按关键词回查权威 transcript，而不需要把全部历史重新塞回上下文。</p>
 *
 * <p>该工具只有读取能力，不会恢复、修改或删除任何 Session。</p>
 */
public final class SessionTool {
    private static final Logger logger = LoggerFactory.getLogger(SessionTool.class);

    private SessionTool() {
    }

    /**
     * 向工具注册表登记 {@code session_search} 的 Schema 和处理器。
     *
     * @param registry Agent 使用的统一工具注册表
     */
    public static void registerTo(ToolRegistry registry) {
        registry.register(new ToolEntry.Builder()
                .name("session_search")
                .toolset("session")
                .schema(Map.of(
                        "description", "搜索历史会话的原始消息。上下文摘要遗漏细节时，先用它找回原文。",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "query", Map.of(
                                                "type", "string",
                                                "description", "要查找的中文或其他文本片段"
                                        ),
                                        "session_id", Map.of(
                                                "type", "string",
                                                "description", "可选，只搜索指定会话"
                                        ),
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "最大结果数，范围 1-20",
                                                "default", 5
                                        )
                                ),
                                "required", List.of("query")
                        )
                ))
                .handler(args -> execute(args, new SessionManager(Constants.getHermesHome())))
                .emoji("🗂️")
                .build());
    }

    /**
     * 校验模型参数、执行历史搜索并包装统一工具响应。
     *
     * @param args Function Calling 传入的参数
     * @param manager 会话生命周期与搜索门面
     * @return {@link ToolRegistry#toolResult(Object)} 或错误 JSON
     */
    public static String execute(Map<String, Object> args, SessionManager manager) {
        Object rawQuery = args.get("query");
        String query = rawQuery instanceof String value ? value : null;
        if (query == null || query.isBlank()) return ToolRegistry.toolError("query 是必填项");

        Object rawSessionId = args.get("session_id");
        String sessionId = rawSessionId instanceof String value && !value.isBlank() ? value : null;
        int limit = args.get("limit") instanceof Number number ? number.intValue() : 5;
        try {
            var matches = manager.searchMessages(query, sessionId, limit);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("query", query);
            if (sessionId != null) result.put("session_id", sessionId);
            result.put("count", matches.size());
            result.put("results", matches);
            return ToolRegistry.toolResult(result);
        } catch (Exception e) {
            logger.error("会话搜索失败: {}", e.getMessage(), e);
            return ToolRegistry.toolError("搜索失败: " + e.getMessage());
        }
    }
}
