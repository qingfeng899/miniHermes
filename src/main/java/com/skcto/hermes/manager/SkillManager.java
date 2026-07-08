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
}
