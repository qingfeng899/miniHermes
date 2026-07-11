package com.skcto.hermes.tool;


import com.skcto.hermes.bean.Skill;
import com.skcto.hermes.bean.ToolEntry;
import com.skcto.hermes.manager.SkillManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * <h3>Skill 管理工具</h3>
 *
 * <p>将 {@link SkillManager} 的 CRUD 操作封装为 LLM 可调用的 6 个工具函数，
 * 使 Agent 能够在对话中自主管理技能库。</p>
 *
 * <h3>注册的工具</h3>
 * <table>
 *   <tr><th>工具名</th><th>对应方法</th><th>说明</th></tr>
 *   <tr><td>{@code skill_create}</td><td>{@link #createSkill}</td><td>创建新技能</td></tr>
 *   <tr><td>{@code skill_search}</td><td>{@link #searchSkills}</td><td>按关键词搜索技能</td></tr>
 *   <tr><td>{@code skill_get}</td><td>{@link #getSkill}</td><td>按名称获取技能详情</td></tr>
 *   <tr><td>{@code skill_update}</td><td>{@link #updateSkill}</td><td>更新技能内容</td></tr>
 *   <tr><td>{@code skill_delete}</td><td>{@link #deleteSkill}</td><td>删除技能</td></tr>
 *   <tr><td>{@code skill_list}</td><td>{@link #listSkills}</td><td>列出所有可用技能</td></tr>
 * </table>
 *
 * @see SkillManager
 * @see com.skcto.hermes.bean.Skill
 */
public class SkillTool {
    private static final Logger logger = LoggerFactory.getLogger(SkillTool.class);
    /** 底层技能管理器，处理文件 I/O 和业务逻辑 */
    private static final SkillManager skillManager = new SkillManager();

    /**
     * 向工具注册表注册全部 6 个 Skill 工具。
     *
     * <p>每个工具都定义了 JSON Schema 参数规格，用于 LLM 的 function calling。
     * 工具分组为 {@code toolset="skills"}，emoji 用于 CLI 终端显示。</p>
     *
     * @param registry 工具注册表单例
     */
    public static void registerTo(ToolRegistry registry) {
        // 创建
        registry.register(new ToolEntry.Builder()
                .name("skill_create")
                .toolset("skills")
                .schema(Map.of(
                        "description", "Create a new skill from a successful workflow",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "name", Map.of(
                                                "type", "string",
                                                "description", "Skill name (lowercase, alphanumeric with hyphens)"
                                        ),
                                        "description", Map.of(
                                                "type", "string",
                                                "description", "Brief description of what the skill does"
                                        ),
                                        "content", Map.of(
                                                "type", "string",
                                                "description", "The skill content/instructions"
                                        ),
                                        "tags", Map.of(
                                                "type", "array",
                                                "items", Map.of("type", "string"),
                                                "description", "Tags for categorization"
                                        )
                                ),
                                "required", List.of("name", "description", "content")
                        )
                ))
                .handler(SkillTool::createSkill)
                .emoji("📝")
                .build());

        // 查询
        registry.register(new ToolEntry.Builder()
                .name("skill_search")
                .toolset("skills")
                .schema(Map.of(
                        "description", "Search for existing skills",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "query", Map.of(
                                                "type", "string",
                                                "description", "Search query"
                                        ),
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "Max results",
                                                "default", 10
                                        )
                                ),
                                "required", List.of("query")
                        )
                ))
                .handler(SkillTool::searchSkills)
                .emoji("🔍")
                .build());

        // 获取skill
        registry.register(new ToolEntry.Builder()
                .name("skill_get")
                .toolset("skills")
                .schema(Map.of(
                        "description", "Get a skill by name",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "name", Map.of(
                                                "type", "string",
                                                "description", "Skill name"
                                        )
                                ),
                                "required", List.of("name")
                        )
                ))
                .handler(SkillTool::getSkill)
                .emoji("📄")
                .build());

        // 更新skill
        registry.register(new ToolEntry.Builder()
                .name("skill_update")
                .toolset("skills")
                .schema(Map.of(
                        "description", "Update an existing skill",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "name", Map.of(
                                                "type", "string",
                                                "description", "Skill name"
                                        ),
                                        "content", Map.of(
                                                "type", "string",
                                                "description", "New content"
                                        ),
                                        "reason", Map.of(
                                                "type", "string",
                                                "description", "Reason for update"
                                        )
                                ),
                                "required", List.of("name", "content", "reason")
                        )
                ))
                .handler(SkillTool::updateSkill)
                .emoji("✏️")
                .build());

        // 删除skill
        registry.register(new ToolEntry.Builder()
                .name("skill_delete")
                .toolset("skills")
                .schema(Map.of(
                        "description", "Delete a skill",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "name", Map.of(
                                                "type", "string",
                                                "description", "Skill name"
                                        )
                                ),
                                "required", List.of("name")
                        )
                ))
                .handler(SkillTool::deleteSkill)
                .emoji("🗑️")
                .build());

        // skill列表
        registry.register(new ToolEntry.Builder()
                .name("skill_list")
                .toolset("skills")
                .schema(Map.of(
                        "description", "List all available skills",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "Max results",
                                                "default", 50
                                        )
                                )
                        )
                ))
                .handler(SkillTool::listSkills)
                .emoji("📚")
                .build());
    }

    /**
     * 创建新技能，写入磁盘并返回技能元信息。
     *
     * @param args {@code name}（技能名）、{@code description}（描述）、
     *             {@code content}（执行指令）、{@code tags}（可选标签列表）
     * @return JSON 格式结果，成功时含 {@code success=true} + 技能详情
     */
    private static String createSkill(Map<String, Object> args) {
        String name = (String) args.get("name");
        String description = (String) args.get("description");
        String content = (String) args.get("content");
        List<String> tags = (List<String>) args.getOrDefault("tags", List.of());

        if (name == null || name.trim().isEmpty()) {
            return ToolRegistry.toolError("Name is required");
        }

        if (description == null || description.trim().isEmpty()) {
            return ToolRegistry.toolError("Description is required");
        }

        if (content == null || content.trim().isEmpty()) {
            return ToolRegistry.toolError("Content is required");
        }

        try {
            Skill skill = skillManager.createSkill(
                    name, description, content, tags, Map.of()
            );

            if (skill == null) {
                return ToolRegistry.toolError("Failed to create skill");
            }

            return ToolRegistry.toolResult(Map.of(
                    "success", true,
                    "name", skill.getName(),
                    "description", skill.getDescription(),
                    "version", skill.getVersion(),
                    "created_at", skill.getCreatedAt().toString()
            ));

        } catch (Exception e) {
            logger.error("Failed to create skill: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Create failed: " + e.getMessage());
        }
    }

    /**
     * 按关键词搜索技能，匹配名称、描述、标签和正文内容。
     *
     * @param args {@code query}（搜索关键词）、{@code limit}（最大返回数，默认 10）
     * @return JSON 格式结果，含 {@code results} 列表和 {@code count}
     */
    private static String searchSkills(Map<String, Object> args) {
        String query = (String) args.get("query");
        int limit = args.containsKey("limit") ? ((Number) args.get("limit")).intValue() : 10;

        if (query == null || query.trim().isEmpty()) {
            return ToolRegistry.toolError("Query is required");
        }

        try {
            List<Skill> skills = skillManager.searchSkills(query);

            List<Map<String, Object>> results = skills.stream()
                    .limit(limit)
                    .map(s -> Map.of(
                            "name", s.getName(),
                            "description", s.getDescription(),
                            "tags", s.getTags(),
                            "version", s.getVersion(),
                            "usage_count", s.getUsageCount()
                    ))
                    .collect(Collectors.toList());

            return ToolRegistry.toolResult(Map.of(
                    "query", query,
                    "results", results,
                    "count", results.size()
            ));

        } catch (Exception e) {
            logger.error("Failed to search skills: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Search failed: " + e.getMessage());
        }
    }

    /**
     * 按名称获取技能的完整信息（含正文内容和所有元数据）。
     *
     * @param args {@code name}（技能名称）
     * @return JSON 格式结果，含技能全部字段，未找到时返回错误
     */
    private static String getSkill(Map<String, Object> args) {
        String name = (String) args.get("name");

        if (name == null || name.trim().isEmpty()) {
            return ToolRegistry.toolError("Name is required");
        }

        try {
            Skill skill = skillManager.loadSkill(name);

            if (skill == null) {
                return ToolRegistry.toolError("Skill not found: " + name);
            }

            return ToolRegistry.toolResult(Map.of(
                    "name", skill.getName(),
                    "description", skill.getDescription(),
                    "content", skill.getContent(),
                    "tags", skill.getTags(),
                    "version", skill.getVersion(),
                    "created_at", skill.getCreatedAt() != null ? skill.getCreatedAt().toString() : "",
                    "updated_at", skill.getUpdatedAt() != null ? skill.getUpdatedAt().toString() : "",
                    "usage_count", skill.getUsageCount()
            ));

        } catch (Exception e) {
            logger.error("Failed to get skill: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Get failed: " + e.getMessage());
        }
    }

    /**
     * 更新已有技能的内容，版本号自动 +1，更新原因记录到元数据。
     *
     * @param args {@code name}（技能名称）、{@code content}（新内容）、
     *             {@code reason}（更新原因，存入 metadata.last_patch_reason）
     * @return JSON 格式结果，成功时含 {@code success=true}
     */
    private static String updateSkill(Map<String, Object> args) {
        String name = (String) args.get("name");
        String content = (String) args.get("content");
        String reason = (String) args.get("reason");

        if (name == null || name.trim().isEmpty()) {
            return ToolRegistry.toolError("Name is required");
        }

        if (content == null || content.trim().isEmpty()) {
            return ToolRegistry.toolError("Content is required");
        }

        if (reason == null || reason.trim().isEmpty()) {
            return ToolRegistry.toolError("Reason is required");
        }

        try {
            boolean success = skillManager.updateSkill(name, content, reason);

            if (!success) {
                return ToolRegistry.toolError("Skill not found or update failed");
            }

            return ToolRegistry.toolResult(Map.of(
                    "success", true,
                    "name", name,
                    "reason", reason
            ));

        } catch (Exception e) {
            logger.error("Failed to update skill: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Update failed: " + e.getMessage());
        }
    }

    /**
     * 删除指定技能（递归删除整个技能目录）。
     *
     * @param args {@code name}（要删除的技能名称）
     * @return JSON 格式结果，成功时含 {@code success=true}
     */
    private static String deleteSkill(Map<String, Object> args) {
        String name = (String) args.get("name");

        if (name == null || name.trim().isEmpty()) {
            return ToolRegistry.toolError("Name is required");
        }

        try {
            boolean success = skillManager.deleteSkill(name);

            if (!success) {
                return ToolRegistry.toolError("Skill not found");
            }

            return ToolRegistry.toolResult(Map.of(
                    "success", true,
                    "name", name
            ));

        } catch (Exception e) {
            logger.error("Failed to delete skill: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Delete failed: " + e.getMessage());
        }
    }

    /**
     * 列出所有可用技能，按更新时间倒序排列。
     *
     * <p>合并用户技能目录和内置技能目录的结果，用户技能优先覆盖同名内置技能。</p>
     *
     * @param args {@code limit}（最大返回数，默认 50）
     * @return JSON 格式结果，含 {@code results} 列表、{@code count} 和 {@code total}
     */
    private static String listSkills(Map<String, Object> args) {
        int limit = args.containsKey("limit") ? ((Number) args.get("limit")).intValue() : 50;

        try {
            List<Skill> skills = skillManager.listSkills();

            List<Map<String, Object>> results = skills.stream()
                    .limit(limit)
                    .map(s -> Map.of(
                            "name", s.getName(),
                            "description", s.getDescription(),
                            "tags", s.getTags(),
                            "version", s.getVersion(),
                            "usage_count", s.getUsageCount()
                    ))
                    .collect(Collectors.toList());

            return ToolRegistry.toolResult(Map.of(
                    "results", results,
                    "count", results.size(),
                    "total", skills.size()
            ));

        } catch (Exception e) {
            logger.error("Failed to list skills: {}", e.getMessage(), e);
            return ToolRegistry.toolError("List failed: " + e.getMessage());
        }
    }
}
