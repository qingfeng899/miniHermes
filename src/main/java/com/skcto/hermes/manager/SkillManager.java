package com.skcto.hermes.manager;

import com.skcto.hermes.bean.Skill;
import com.skcto.hermes.constant.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 技能管理器。
 *
 * <p>用于统一管理 Agent 的技能（Skill）生命周期，典型职责包括：</p>
 * <ul>
 *     <li>技能的创建、更新与版本管理</li>
 *     <li>技能的检索、匹配与复用</li>
 *     <li>与会话提取结果联动，接收技能候选并决定是否入库</li>
 * </ul>
 *
 * <p>当前类为占位实现，后续可与 {@link MemoryManager}、
 * {@link com.skcto.hermes.extract.KnowledgeExtractor} 协作，
 * 完成“技能提取 → 技能存储 → 技能调用”的完整链路。</p>
 */
public class SkillManager {
    private static final Logger logger = LoggerFactory.getLogger(SkillManager.class);
    // 排除的目录
    private static final Set<String> EXCLUDED_DIRS = Set.of(".git", ".github", ".hub");

    private final Path skillsDir;
    private final Path builtinSkillsDir;

    public SkillManager() {
        this.skillsDir = Constants.getHermesHome().resolve("skills");
        this.builtinSkillsDir = Path.of("skills");

        try {
            Files.createDirectories(skillsDir);
        } catch (IOException e) {
            logger.error("Failed to create skills directory: {}", e.getMessage());
        }
    }


    /**
     * 创建skill
     * 目录结构: ~/.hermes/skills/{name}/SKILL.md
     */
    public Skill createSkill(String name, String description, String content,
                             List<String> tags, Map<String, Object> metadata) {
        try {
            // 校验名字
            String safeName = name.toLowerCase().replaceAll("[^a-z0-9_-]", "_");

            Skill skill = new Skill();
            skill.setName(safeName);
            skill.setDescription(description);
            skill.setContent(content);
            skill.setTags(tags != null ? tags : new ArrayList<>());
            skill.setMetadata(metadata != null ? metadata : new HashMap<>());
            skill.setCreatedAt(Instant.now());
            skill.setUpdatedAt(Instant.now());
            skill.setVersion(1);
            skill.setUsageCount(0);

            // Create skill directory
            Path skillDir = skillsDir.resolve(safeName);
            Files.createDirectories(skillDir);

            // Create subdirectories
            Files.createDirectories(skillDir.resolve("references"));
            Files.createDirectories(skillDir.resolve("scripts"));
            Files.createDirectories(skillDir.resolve("assets"));

            // Save main SKILL.md
            Path skillFile = skillDir.resolve("SKILL.md");
            saveSkillToFile(skill, skillFile);

            logger.info("Created skill: {} at {}", safeName, skillDir);
            return skill;

        } catch (Exception e) {
            logger.error("Failed to create skill: {}", e.getMessage(), e);
            return null;
        }
    }

    private void saveSkillToFile(Skill skill, Path path) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("name: ").append(skill.getName()).append("\n");
        sb.append("description: ").append(skill.getDescription()).append("\n");
        sb.append("version: ").append(skill.getVersion()).append("\n");
        sb.append("created_at: ").append(skill.getCreatedAt()).append("\n");
        sb.append("updated_at: ").append(skill.getUpdatedAt()).append("\n");
        sb.append("tags: [").append(String.join(", ", skill.getTags())).append("]\n");
        sb.append("usage_count: ").append(skill.getUsageCount()).append("\n");
        //元数据
        if (skill.getMetadata() != null && !skill.getMetadata().isEmpty()) {
            sb.append("metadata:\n");
            for (Map.Entry<String, Object> entry : skill.getMetadata().entrySet()) {
                sb.append("  ").append(entry.getKey()).append(": ").append(entry.getValue()).append("\n");
            }
        }
        sb.append("---\n\n");


        sb.append(skill.getContent());

        Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
    }

    /**
     * 展示所有技能
     */
    public List<Skill> listSkills() {
        List<Skill> skills = new ArrayList<>();
        Set<String> seenNames = new HashSet<>();

        // 加载用户技能
        if (Files.exists(skillsDir)) {
            try (Stream<Path> paths = Files.list(skillsDir)) {
                paths.filter(p -> Files.isDirectory(p))
                        .filter(p -> !EXCLUDED_DIRS.contains(p.getFileName().toString()))
                        .forEach(p -> {
                            Path skillFile = p.resolve("SKILL.md");
                            if (Files.exists(skillFile)) {
                                Skill skill = loadSkillFromFile(skillFile);
                                if (skill != null) {
                                    skills.add(skill);
                                    seenNames.add(skill.getName());
                                }
                            }
                        });
            } catch (Exception e) {
                logger.debug("Failed to list user skills: {}", e.getMessage());
            }
        }

        // 加载内置技能
        if (Files.exists(builtinSkillsDir)) {
            try (Stream<Path> paths = Files.list(builtinSkillsDir)) {
                paths.filter(p -> Files.isDirectory(p))
                        .filter(p -> !EXCLUDED_DIRS.contains(p.getFileName().toString()))
                        .forEach(p -> {
                            Path skillFile = p.resolve("SKILL.md");
                            if (Files.exists(skillFile)) {
                                Skill skill = loadSkillFromFile(skillFile);
                                if (skill != null && !seenNames.contains(skill.getName())) {
                                    skills.add(skill);
                                }
                            }
                        });
            } catch (Exception e) {
                logger.debug("Failed to list builtin skills: {}", e.getMessage());
            }
        }

        return skills.stream()
                .sorted((a, b) -> b.getUpdatedAt().compareTo(a.getUpdatedAt()))
                .collect(Collectors.toList());
    }


    /**
     * 从硬盘加载技能
     */
    private Skill loadSkillFromFile(Path file) {
        try {
            String content = Files.readString(file, StandardCharsets.UTF_8);

            // 解析md元数据
            Pattern pattern = Pattern.compile("^---\\n(.*?)\\n---\\n\\n(.*)$", Pattern.DOTALL);
            Matcher matcher = pattern.matcher(content);

            String frontmatter = matcher.group(1);
            String skillContent = matcher.group(2);

            Skill skill = new Skill();
            skill.setContent(skillContent);

            // 解析数据
            for (String line : frontmatter.split("\\n")) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String key = line.substring(0, colon).trim();
                    String value = line.substring(colon + 1).trim();

                    switch (key) {
                        case "name": skill.setName(value); break;
                        case "description": skill.setDescription(value); break;
                        case "version": skill.setVersion(Integer.parseInt(value)); break;
                        case "created_at": skill.setCreatedAt(Instant.parse(value)); break;
                        case "updated_at": skill.setUpdatedAt(Instant.parse(value)); break;
                        case "tags":
                            skill.setTags(Arrays.asList(value.replace("[", "").replace("]", "").split(",\\s*")));
                            break;
                        case "usage_count": skill.setUsageCount(Integer.parseInt(value)); break;
                    }
                }
            }

            return skill;

        } catch (Exception e) {
            logger.error("Failed to load skill from {}: {}", file, e.getMessage());
            return null;
        }
    }
    /**
     * 根据名称查找Skill.
     * Searches ~/.hermes/skills/{name}/SKILL.md
     */
    public Skill loadSkill(String name) {
        String safeName = name.toLowerCase().replaceAll("[^a-z0-9_-]", "_");

        // Check user skills first
        Path userSkillDir = skillsDir.resolve(safeName);
        Path userSkillFile = userSkillDir.resolve("SKILL.md");
        if (Files.exists(userSkillFile)) {
            return loadSkillFromFile(userSkillFile);
        }

        // Check builtin skills
        Path builtinSkillDir = builtinSkillsDir.resolve(safeName);
        Path builtinSkillFile = builtinSkillDir.resolve("SKILL.md");
        if (Files.exists(builtinSkillFile)) {
            return loadSkillFromFile(builtinSkillFile);
        }

        return null;
    }
    /**
     * 根据标签或名字搜索技能
     */
    public List<Skill> searchSkills(String query) {
        String lowerQuery = query.toLowerCase();

        return listSkills().stream()
                .filter(s ->
                        s.getName().toLowerCase().contains(lowerQuery) ||
                                (s.getDescription() != null && s.getDescription().toLowerCase().contains(lowerQuery)) ||
                                s.getTags().stream().anyMatch(t -> t.toLowerCase().contains(lowerQuery)) ||
                                s.getContent().toLowerCase().contains(lowerQuery)
                )
                .collect(Collectors.toList());
    }
    /**
     * Update an existing skill.
     */
    public boolean updateSkill(String name, String content, String reason) {
        Skill skill = loadSkill(name);
        if (skill == null) {
            return false;
        }

        try {
            skill.setContent(content);
            skill.setUpdatedAt(Instant.now());
            skill.setVersion(skill.getVersion() + 1);

            if (skill.getMetadata() == null) {
                skill.setMetadata(new HashMap<>());
            }
            skill.getMetadata().put("last_patch_reason", reason);
            skill.getMetadata().put("last_patch_time", Instant.now().toString());

            Path skillDir = skillsDir.resolve(skill.getName());
            Path skillFile = skillDir.resolve("SKILL.md");
            saveSkillToFile(skill, skillFile);

            logger.info("Updated skill: {} (v{})", skill.getName(), skill.getVersion());
            return true;

        } catch (Exception e) {
            logger.error("Failed to update skill: {}", e.getMessage(), e);
            return false;
        }
    }
    /**
     * Delete a skill.
     */
    public boolean deleteSkill(String name) {
        try {
            String safeName = name.toLowerCase().replaceAll("[^a-z0-9_-]", "_");
            Path skillDir = skillsDir.resolve(safeName);
            if (Files.exists(skillDir)) {
                deleteDirectory(skillDir);
                logger.info("Deleted skill: {}", safeName);
                return true;
            }
            return false;
        } catch (Exception e) {
            logger.error("Failed to delete skill: {}", e.getMessage(), e);
            return false;
        }
    }



    private void deleteDirectory(Path dir) throws IOException {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder())
                    .forEach(p -> {
                        try {
                            Files.delete(p);
                        } catch (IOException e) {
                            logger.warn("Failed to delete: {}", p);
                        }
                    });
        }
    }

    /**
     * Increment usage count for a skill.
     */
    public void recordUsage(String name) {
        Skill skill = loadSkill(name);
        if (skill != null) {
            skill.setUsageCount(skill.getUsageCount() + 1);
            skill.getMetadata().put("last_used", Instant.now().toString());

            try {
                Path skillDir = skillsDir.resolve(skill.getName());
                Path skillFile = skillDir.resolve("SKILL.md");
                saveSkillToFile(skill, skillFile);
            } catch (Exception e) {
                logger.debug("Failed to update usage count: {}", e.getMessage());
            }
        }
    }


}
