package com.skcto.hermes.tool;

import com.skcto.hermes.bean.ToolEntry;
import com.skcto.hermes.manager.MemoryManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * <h3>记忆管理工具集</h3>
 * <p>为 LLM 提供持久化记忆能力的工具注册器，与 Python Hermes 实现对齐。</p>
 *
 * <h3>两套并行记忆体系</h3>
 * <ul>
 *     <li><b>MEMORY.md</b>：环境信息、系统状态、学习到的模式</li>
 *     <li><b>USER.md</b>：用户偏好、个人信息</li>
 * </ul>
 *
 * <h3>注册的工具</h3>
 * <table>
 *     <tr><td>🧠 memory_save</td><td>保存记忆到指定分类</td></tr>
 *     <tr><td>🔍 memory_search</td><td>跨分类搜索记忆</td></tr>
 *     <tr><td>📋 memory_get</td><td>按分类获取记忆</td></tr>
 *     <tr><td>🗑️ memory_delete</td><td>按子串匹配删除记忆</td></tr>
 *     <tr><td>✏️ memory_replace</td><td>按子串匹配替换记忆</td></tr>
 * </table>
 *
 * <p>条目分隔符：{@code §}（section sign）</p>
 *
 * @see MemoryManager
 */
public class MemoryTool {
    private static final Logger logger = LoggerFactory.getLogger(MemoryTool.class);
    private static final MemoryManager memoryManager = new MemoryManager();

    /**
     * 向工具注册器注册所有记忆相关工具。
     *
     * @param registry 工具注册表{@link ToolRegistry}的实例
     */
    public static void registerTo(ToolRegistry registry) {
        // memory_save - 保存记忆
        registry.register(new ToolEntry.Builder()
                .name("memory_save")
                .toolset("memory")
                .schema(Map.of(
                        "description", "保存持久化记忆。category='memory' 用于环境/学习信息，'user' 用于用户偏好。",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "category", Map.of(
                                                "type", "string",
                                                "enum", List.of("memory", "user"),
                                                "description", "记忆分类：'memory' 环境/学习信息，'user' 用户偏好"
                                        ),
                                        "content", Map.of(
                                                "type", "string",
                                                "description", "要记住的内容"
                                        )
                                ),
                                "required", List.of("category", "content")
                        )
                ))
                .handler(MemoryTool::saveMemory)
                .emoji("🧠")
                .build());

        // memory_search - 搜索记忆
        registry.register(new ToolEntry.Builder()
                .name("memory_search")
                .toolset("memory")
                .schema(Map.of(
                        "description", "在 MEMORY.md 和 USER.md 中搜索相关记忆",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "query", Map.of(
                                                "type", "string",
                                                "description", "搜索关键词"
                                        ),
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "最大返回数量",
                                                "default", 5
                                        )
                                ),
                                "required", List.of("query")
                        )
                ))
                .handler(MemoryTool::searchMemory)
                .emoji("🔍")
                .build());

        // memory_get - 按分类获取
        registry.register(new ToolEntry.Builder()
                .name("memory_get")
                .toolset("memory")
                .schema(Map.of(
                        "description", "按分类获取记忆列表",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "category", Map.of(
                                                "type", "string",
                                                "enum", List.of("memory", "user"),
                                                "description", "要获取的分类"
                                        ),
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "最大返回数量",
                                                "default", 10
                                        )
                                ),
                                "required", List.of("category")
                        )
                ))
                .handler(MemoryTool::getMemory)
                .emoji("📋")
                .build());

        // memory_delete - 删除记忆
        registry.register(new ToolEntry.Builder()
                .name("memory_delete")
                .toolset("memory")
                .schema(Map.of(
                        "description", "按子串匹配删除记忆条目",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "category", Map.of(
                                                "type", "string",
                                                "enum", List.of("memory", "user"),
                                                "description", "要删除的分类"
                                        ),
                                        "substring", Map.of(
                                                "type", "string",
                                                "description", "用于匹配删除的子串"
                                        )
                                ),
                                "required", List.of("category", "substring")
                        )
                ))
                .handler(MemoryTool::deleteMemory)
                .emoji("🗑️")
                .build());

        // memory_replace - 替换记忆
        registry.register(new ToolEntry.Builder()
                .name("memory_replace")
                .toolset("memory")
                .schema(Map.of(
                        "description", "按子串匹配替换记忆条目",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "category", Map.of(
                                                "type", "string",
                                                "enum", List.of("memory", "user"),
                                                "description", "要替换的分类"
                                        ),
                                        "old_substring", Map.of(
                                                "type", "string",
                                                "description", "用于匹配的子串"
                                        ),
                                        "new_content", Map.of(
                                                "type", "string",
                                                "description", "替换后的新内容"
                                        )
                                ),
                                "required", List.of("category", "old_substring", "new_content")
                        )
                ))
                .handler(MemoryTool::replaceMemory)
                .emoji("✏️")
                .build());
    }

    // ==================== Handler Methods ====================

    /**
     * 保存记忆到 MEMORY.md 或 USER.md。
     *
     * @param args 包含 category（分类）和 content（内容）
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "success": true,
     *   "category": "user",
     *   "content_preview": "用户偏好暗色主题..."
     * }
     * }</pre>
     */
    private static String saveMemory(Map<String, Object> args) {
        String category = (String) args.get("category");
        String content = (String) args.get("content");

        String validationError = validateRequired("category", category, "content", content);
        if (validationError != null) {
            return validationError;
        }

        try {
            boolean success = "user".equals(category)
                    ? memoryManager.addUser(content)
                    : memoryManager.addMemory(content);

            if (!success) {
                return ToolRegistry.toolError("保存失败（可能被安全检查拦截）");
            }

            return ToolRegistry.toolResult(Map.of(
                    "success", true,
                    "category", category,
                    "content_preview", content.substring(0, Math.min(100, content.length()))
            ));

        } catch (Exception e) {
            logger.error("保存记忆失败: {}", e.getMessage(), e);
            return ToolRegistry.toolError("保存失败: " + e.getMessage());
        }
    }

    /**
     * 跨分类搜索记忆。
     *
     * @param args 包含 query（搜索关键词）和 limit（最大返回数，默认5）
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "query": "Java",
     *   "results": ["使用 Java 21 开发", "..."],
     *   "count": 2
     * }
     * }</pre>
     */
    private static String searchMemory(Map<String, Object> args) {
        String query = (String) args.get("query");
        int limit = ((Number) args.getOrDefault("limit", 5)).intValue();

        String validationError = validateRequired("query", query);
        if (validationError != null) {
            return validationError;
        }

        try {
            List<String> results = memoryManager.searchByQuery(query, limit);

            return ToolRegistry.toolResult(Map.of(
                    "query", query,
                    "results", results,
                    "count", results.size()
            ));

        } catch (Exception e) {
            logger.error("搜索记忆失败: {}", e.getMessage(), e);
            return ToolRegistry.toolError("搜索失败: " + e.getMessage());
        }
    }

    /**
     * 按分类获取记忆列表。
     *
     * @param args 包含 category（分类）和 limit（最大返回数，默认10）
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "category": "user",
     *   "results": ["偏好暗色主题", "使用 Java 21"],
     *   "count": 2
     * }
     * }</pre>
     */
    private static String getMemory(Map<String, Object> args) {
        String category = (String) args.get("category");
        int limit = ((Number) args.getOrDefault("limit", 10)).intValue();

        String validationError = validateRequired("category", category);
        if (validationError != null) {
            return validationError;
        }

        try {
            List<String> results = memoryManager.searchByCategory(category, limit);

            return ToolRegistry.toolResult(Map.of(
                    "category", category,
                    "results", results,
                    "count", results.size()
            ));

        } catch (Exception e) {
            logger.error("获取记忆失败: {}", e.getMessage(), e);
            return ToolRegistry.toolError("获取失败: " + e.getMessage());
        }
    }

    /**
     * 按子串匹配删除记忆条目。
     *
     * @param args 包含 category（分类）和 substring（匹配子串）
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "success": true,
     *   "category": "user",
     *   "substring": "暗色主题"
     * }
     * }</pre>
     */
    private static String deleteMemory(Map<String, Object> args) {
        String category = (String) args.get("category");
        String substring = (String) args.get("substring");

        String validationError = validateRequired("category", category, "substring", substring);
        if (validationError != null) {
            return validationError;
        }

        try {
            boolean deleted = memoryManager.deleteByContent(category, substring);

            return ToolRegistry.toolResult(Map.of(
                    "success", deleted,
                    "category", category,
                    "substring", substring
            ));

        } catch (Exception e) {
            logger.error("删除记忆失败: {}", e.getMessage(), e);
            return ToolRegistry.toolError("删除失败: " + e.getMessage());
        }
    }

    /**
     * 按子串匹配替换记忆条目。
     *
     * @param args 包含 category（分类）、old_substring（匹配子串）、new_content（新内容）
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "success": true,
     *   "category": "memory",
     *   "old_substring": "旧内容"
     * }
     * }</pre>
     */
    private static String replaceMemory(Map<String, Object> args) {
        String category = (String) args.get("category");
        String oldSubstring = (String) args.get("old_substring");
        String newContent = (String) args.get("new_content");

        String validationError = validateRequired(
                "category", category,
                "old_substring", oldSubstring,
                "new_content", newContent
        );
        if (validationError != null) {
            return validationError;
        }

        try {
            boolean replaced = memoryManager.replaceByContent(category, oldSubstring, newContent);

            return ToolRegistry.toolResult(Map.of(
                    "success", replaced,
                    "category", category,
                    "old_substring", oldSubstring
            ));

        } catch (Exception e) {
            logger.error("替换记忆失败: {}", e.getMessage(), e);
            return ToolRegistry.toolError("替换失败: " + e.getMessage());
        }
    }

    // ==================== Helper Methods ====================

    /**
     * 校验必填参数（可变参数版本）。
     * <p>{@code MemoryTool}的内部私有调用方法</p>
     * @param pairs 参数名-参数值对，如 "category", category, "content", content
     * @return 校验失败时返回错误信息，成功返回 null
     */
    private static String validateRequired(Object... pairs) {
        for (int i = 0; i < pairs.length; i += 2) {
            String name = (String) pairs[i];
            String value = (String) pairs[i + 1];
            if (value == null || value.trim().isEmpty()) {
                return ToolRegistry.toolError(name + " 是必填项");
            }
        }
        return null;
    }
}
