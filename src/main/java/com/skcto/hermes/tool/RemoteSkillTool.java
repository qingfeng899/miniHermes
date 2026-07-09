package com.skcto.hermes.tool;


import com.skcto.hermes.bean.ToolEntry;
import com.skcto.hermes.http.SkillHubClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Remote skill installation tools using SkillHubClient.
 * Allows installing, updating, and managing skills from remote registries.
 */
public class RemoteSkillTool {
    private static final Logger logger = LoggerFactory.getLogger(RemoteSkillTool.class);
    private static final SkillHubClient skillHubClient = new SkillHubClient(
            java.nio.file.Paths.get(System.getProperty("user.home"), ".skhermes", "skills")
    );

    /**
     * Register remote skill management tools.
     */
    public static void registerTo(ToolRegistry registry) {
        // skill_install - Install a skill from remote registry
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

        // skill_search_remote - Search for skills in remote registry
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

        // skill_update_remote - Update an installed skill to latest version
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

        // skill_uninstall - Uninstall a skill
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

        // skill_list_installed - List all installed skills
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

        // skill_sync_all - Sync all installed skills to latest versions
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

    /**
     * Install a skill from remote registry.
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
     * Search for skills in remote registry.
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
     * Update a skill to latest version.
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
     * Uninstall a skill.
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
     * List all installed skills.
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
     * Sync all installed skills to latest versions.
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
