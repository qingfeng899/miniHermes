package com.skcto.hermes.tool;


import com.skcto.hermes.bean.ToolEntry;
import com.skcto.hermes.constant.Constants;
import com.skcto.hermes.http.SkillHubClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * <h3>远程技能管理工具集</h3>
 * <p>为 LLM 提供远程技能注册表的安装、搜索、更新、卸载能力的工具注册器，
 * 底层通过 {@link com.skcto.hermes.http.SkillHubClient} 与远程仓库通信。</p>
 *
 * <h3>本地存储</h3>
 * <p>所有安装的技能保存在 {@code ~/.skhermes/skills/} 目录下，
 * 安装时从远程下载 ZIP 包并解压到本地。</p>
 *
 * <h3>注册的工具</h3>
 * <table>
 *     <tr><td>📥 skill_install</td><td>从远程注册表安装指定技能（可指定版本，默认 latest）</td></tr>
 *     <tr><td>🔍 skill_search_remote</td><td>在远程注册表中搜索技能</td></tr>
 *     <tr><td>🔄 skill_update_remote</td><td>将已安装技能更新到最新版本</td></tr>
 *     <tr><td>🗑️ skill_uninstall</td><td>卸载本地已安装的技能</td></tr>
 *     <tr><td>📚 skill_list_installed</td><td>列出所有本地已安装的技能</td></tr>
 *     <tr><td>⚡ skill_sync_all</td><td>将所有已安装技能批量更新到最新版本</td></tr>
 * </table>
 *
 * @see com.skcto.hermes.http.SkillHubClient
 */
public class RemoteSkillTool {
    private static final Logger logger = LoggerFactory.getLogger(RemoteSkillTool.class);

    /** 技能仓库客户端，指向 {@code ~/.skhermes/skills/} 本地目录 */
    private static final SkillHubClient skillHubClient = new SkillHubClient(
            Constants.getHermesHome().resolve("skills")
    );

    /**
     * 向工具注册器注册所有远程技能管理工具。
     *
     * <p>注册的工具按 {@code toolset = "remote_skills"} 分组，
     * 便于在 tool list 中按工具集过滤展示。
     *
     * @param registry 工具注册表{@link ToolRegistry}的单例实例
     */
    public static void registerTo(ToolRegistry registry) {
        // skill_install - 从远程注册表安装技能
        registry.register(new ToolEntry.Builder()
                .name("skill_install")
                .toolset("remote_skills")
                .schema(Map.of(
                        "description", "Install a skill from the remote skill registry",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "skill_id", Map.of(
                                                "type", "string",
                                                "description", "The ID of the skill to install"
                                        ),
                                        "version", Map.of(
                                                "type", "string",
                                                "description", "Specific version to install (optional, defaults to latest)"
                                        )
                                ),
                                "required", List.of("skill_id")
                        )
                ))
                .handler(RemoteSkillTool::installSkill)
                .emoji("📥")
                .build());

        // skill_search_remote - 在远程注册表中搜索技能
        registry.register(new ToolEntry.Builder()
                .name("skill_search_remote")
                .toolset("remote_skills")
                .schema(Map.of(
                        "description", "Search for skills in the remote skill registry",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "query", Map.of(
                                                "type", "string",
                                                "description", "Search query"
                                        ),
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "Maximum number of results",
                                                "default", 10
                                        )
                                ),
                                "required", List.of("query")
                        )
                ))
                .handler(RemoteSkillTool::searchRemoteSkills)
                .emoji("🔍")
                .build());

        // skill_update_remote - 将已安装技能更新到最新版本
        registry.register(new ToolEntry.Builder()
                .name("skill_update_remote")
                .toolset("remote_skills")
                .schema(Map.of(
                        "description", "Update an installed skill to the latest version from remote registry",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "skill_id", Map.of(
                                                "type", "string",
                                                "description", "The ID of the skill to update"
                                        )
                                ),
                                "required", List.of("skill_id")
                        )
                ))
                .handler(RemoteSkillTool::updateSkill)
                .emoji("🔄")
                .build());

        // skill_uninstall - 卸载本地已安装的技能
        registry.register(new ToolEntry.Builder()
                .name("skill_uninstall")
                .toolset("remote_skills")
                .schema(Map.of(
                        "description", "Uninstall a locally installed skill",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "skill_id", Map.of(
                                                "type", "string",
                                                "description", "The ID of the skill to uninstall"
                                        )
                                ),
                                "required", List.of("skill_id")
                        )
                ))
                .handler(RemoteSkillTool::uninstallSkill)
                .emoji("🗑️")
                .build());

        // skill_list_installed - 列出所有本地已安装的技能
        registry.register(new ToolEntry.Builder()
                .name("skill_list_installed")
                .toolset("remote_skills")
                .schema(Map.of(
                        "description", "List all locally installed skills",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of()
                        )
                ))
                .handler(RemoteSkillTool::listInstalledSkills)
                .emoji("📚")
                .build());

        // skill_sync_all - 将所有已安装技能批量更新到最新版本
        registry.register(new ToolEntry.Builder()
                .name("skill_sync_all")
                .toolset("remote_skills")
                .schema(Map.of(
                        "description", "Sync all installed skills to their latest versions",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of()
                        )
                ))
                .handler(RemoteSkillTool::syncAllSkills)
                .emoji("⚡")
                .build());
    }

    // ==================== Handler Methods ====================

    /**
     * 从远程注册表安装指定技能到本地。
     *
     * @param args 包含 skill_id（必填）和 version（可选，默认 latest）
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "success": true,
     *   "message": "Skill 'xxx' installed successfully",
     *   "skill_id": "xxx",
     *   "version": "latest"
     * }
     * }</pre>
     */
    private static String installSkill(Map<String, Object> args) {
        String skillId = (String) args.get("skill_id");
        String version = (String) args.get("version");

        if (skillId == null || skillId.trim().isEmpty()) {
            return ToolRegistry.toolError("Skill ID is required");
        }

        try {
            boolean success = skillHubClient.install(skillId, version);

            if (success) {
                return ToolRegistry.toolResult(Map.of(
                        "success", true,
                        "message", "Skill '" + skillId + "' installed successfully",
                        "skill_id", skillId,
                        "version", version != null ? version : "latest"
                ));
            } else {
                return ToolRegistry.toolError("Failed to install skill: " + skillId);
            }

        } catch (Exception e) {
            logger.error("Failed to install skill {}: {}", skillId, e.getMessage(), e);
            return ToolRegistry.toolError("Installation failed: " + e.getMessage());
        }
    }

    /**
     * 在远程注册表中搜索技能。
     *
     * <p>返回的每条技能信息包含 id、name、description、version、author、rating。</p>
     *
     * @param args 包含 query（搜索关键词）和 limit（最大返回数，默认 10）
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "query": "python",
     *   "results": [{"id": "...", "name": "...", "version": "1.0", ...}],
     *   "count": 5
     * }
     * }</pre>
     */
    private static String searchRemoteSkills(Map<String, Object> args) {
        String query = (String) args.get("query");
        int limit = args.containsKey("limit") ? ((Number) args.get("limit")).intValue() : 10;

        if (query == null || query.trim().isEmpty()) {
            return ToolRegistry.toolError("Search query is required");
        }

        try {
            List<SkillHubClient.SkillInfo> skills = skillHubClient.search(query, limit);
            List<Map<String, Object>> results = skills.stream()
                    .map(skill -> {
                        Map<String, Object> map = new HashMap<>();
                        map.put("id", skill.id());
                        map.put("name", skill.name());
                        map.put("description", skill.description());
                        map.put("version", skill.version());
                        map.put("author", skill.author());
                        map.put("rating", skill.rating());
                        return map;
                    }).collect(Collectors.toList());

            return ToolRegistry.toolResult(Map.of(
                    "query", query,
                    "results", results,
                    "count", results.size()
            ));

        } catch (Exception e) {
            logger.error("Failed to search remote skills: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Search failed: " + e.getMessage());
        }
    }

    /**
     * 将已安装技能更新到远程最新版本。
     *
     * @param args 包含 skill_id（已安装技能的 ID）
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "success": true,
     *   "message": "Skill 'xxx' updated successfully",
     *   "skill_id": "xxx"
     * }
     * }</pre>
     */
    private static String updateSkill(Map<String, Object> args) {
        String skillId = (String) args.get("skill_id");

        if (skillId == null || skillId.trim().isEmpty()) {
            return ToolRegistry.toolError("Skill ID is required");
        }

        try {
            boolean success = skillHubClient.update(skillId);

            if (success) {
                return ToolRegistry.toolResult(Map.of(
                        "success", true,
                        "message", "Skill '" + skillId + "' updated successfully",
                        "skill_id", skillId
                ));
            } else {
                return ToolRegistry.toolError("Failed to update skill: " + skillId);
            }

        } catch (Exception e) {
            logger.error("Failed to update skill {}: {}", skillId, e.getMessage(), e);
            return ToolRegistry.toolError("Update failed: " + e.getMessage());
        }
    }

    /**
     * 卸载本地已安装的技能。
     *
     * @param args 包含 skill_id（要卸载的技能 ID）
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "success": true,
     *   "message": "Skill 'xxx' uninstalled successfully",
     *   "skill_id": "xxx"
     * }
     * }</pre>
     */
    private static String uninstallSkill(Map<String, Object> args) {
        String skillId = (String) args.get("skill_id");

        if (skillId == null || skillId.trim().isEmpty()) {
            return ToolRegistry.toolError("Skill ID is required");
        }

        try {
            boolean success = skillHubClient.uninstall(skillId);

            if (success) {
                return ToolRegistry.toolResult(Map.of(
                        "success", true,
                        "message", "Skill '" + skillId + "' uninstalled successfully",
                        "skill_id", skillId
                ));
            } else {
                return ToolRegistry.toolError("Skill not found or uninstall failed: " + skillId);
            }

        } catch (Exception e) {
            logger.error("Failed to uninstall skill {}: {}", skillId, e.getMessage(), e);
            return ToolRegistry.toolError("Uninstall failed: " + e.getMessage());
        }
    }

    /**
     * 列出所有本地已安装的技能。
     *
     * @param args 无参数
     * @return 格式化结果：
     * <pre>{@code
     * {
     *   "installed_skills": ["skill-a", "skill-b"],
     *   "count": 2
     * }
     * }</pre>
     */
    private static String listInstalledSkills(Map<String, Object> args) {
        try {
            List<String> installedSkills = skillHubClient.listInstalled();

            return ToolRegistry.toolResult(Map.of(
                    "installed_skills", installedSkills,
                    "count", installedSkills.size()
            ));

        } catch (Exception e) {
            logger.error("Failed to list installed skills: {}", e.getMessage(), e);
            return ToolRegistry.toolError("List failed: " + e.getMessage());
        }
    }

    /**
     * 将所有已安装技能批量更新到最新版本。
     *
     * @param args 无参数
     * @return 格式化结果，包含每个技能的更新成功/失败详情：
     * <pre>{@code
     * {
     *   "success": true,
     *   "total": 5,
     *   "successful_updates": 4,
     *   "failed_updates": 1,
     *   "details": {"skill-a": true, "skill-b": false}
     * }
     * }</pre>
     */
    private static String syncAllSkills(Map<String, Object> args) {
        try {
            Map<String, Boolean> results = skillHubClient.syncAll();

            long successCount = results.values().stream().filter(Boolean::booleanValue).count();
            long failCount = results.size() - successCount;

            return ToolRegistry.toolResult(Map.of(
                    "success", true,
                    "total", results.size(),
                    "successful_updates", successCount,
                    "failed_updates", failCount,
                    "details", results
            ));

        } catch (Exception e) {
            logger.error("Failed to sync all skills: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Sync failed: " + e.getMessage());
        }
    }
}
