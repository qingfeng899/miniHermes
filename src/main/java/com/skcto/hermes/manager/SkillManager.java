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
 * <h3>技能管理器</h3>
 *
 * <p>统一管理 Agent 技能（Skill）的完整生命周期：创建、查询、更新、删除。</p>
 *
 * <h3>目录结构</h3>
 * <pre>
 * ~/.skhermes/skills/       ← 用户技能（优先级高，覆盖内置）
 * skills/                   ← 内置技能（项目自带）
 * └── {name}/
 *     ├── SKILL.md          ← 技能主文件（YAML frontmatter + Markdown 正文）
 *     ├── references/       ← 参考文档
 *     ├── scripts/          ← 辅助脚本
 *     └── assets/           ← 资源文件
 * </pre>
 *
 * <h3>文件格式</h3>
 * <p>每个技能存储为一个 SKILL.md 文件，头部使用 YAML frontmatter
 * 记录 name、description、version 等元数据，正文为技能执行指令。</p>
 *
 * <h3>优先级规则</h3>
 * <p>用户技能目录（{@code ~/.skhermes/skills/}）中的技能优先于内置目录
 * （{@code skills/}）中的同名技能，用户可通过 {@link #createSkill} 覆盖内置行为。</p>
 *
 * @see com.skcto.hermes.bean.Skill
 * @see com.skcto.hermes.tool.SkillTool
 */
public class SkillManager {
    private static final Logger logger = LoggerFactory.getLogger(SkillManager.class);
    /** 加载技能时排除的目录名 */
    private static final Set<String> EXCLUDED_DIRS = Set.of(".git", ".github", ".hub");

    /** 用户技能根目录（{@code ~/.skhermes/skills/}），覆盖优先级高于内置 */
    private final Path skillsDir;
    /** 项目内置技能根目录（{@code skills/}） */
    private final Path builtinSkillsDir;

    /**
     * 创建技能管理器，确保用户技能目录存在。
     */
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
     * <b>创建</b>: 创建新技能，生成目录结构并写入 SKILL.md。
     *
     * <p>名称会自动转为安全格式（小写，非法字符替换为下划线）。
     * 同时创建 references/、scripts/、assets/ 子目录。</p>
     *
     * @param name        技能名称（唯一标识）
     * @param description 一句话描述
     * @param content     技能执行指令（Markdown 格式）
     * @param tags        分类标签列表，可为空
     * @param metadata    扩展元数据，可为空
     * @return 创建成功的 Skill 对象，失败返回 null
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

    /**
     * 将 Skill 对象序列化为 SKILL.md 文件。
     *
     * <p>格式：YAML frontmatter 头部 + 空行 + Markdown 正文。</p>
     *
     * @param skill 待序列化的技能对象
     * @param path  目标文件路径
     */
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
     * <b>查询</b>: 列出所有可用技能，合并用户目录和内置目录的结果。
     *
     * <p>用户技能优先级高于内置技能：同名技能以用户版本为准（用户版本先加入，
     * 内置同名技能被跳过）。结果按更新时间倒序排列。</p>
     * <p>底层调用{@link #loadSkillFromFile(Path)}反序列化成java对象</p>
     *
     * @return <b>反序列化：</b>去重后的技能列表，按更新时间排序（最新的在前）
     */
    public List<Skill> listSkills() {
        List<Skill> skills = new ArrayList<>();
        Set<String> seenNames = new HashSet<>();

        // 加载用户技能
        if (Files.exists(skillsDir)) {
            try (Stream<Path> paths = Files.list(skillsDir)) {
                paths.filter(Files::isDirectory)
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
                paths.filter(Files::isDirectory)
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
                .sorted(Comparator.comparing(Skill::getUpdatedAt))
                .collect(Collectors.toList());
    }


    /**
     *  从磁盘文件加载单个技能。
     *
     * <p><b>反序列化核心实现</b>:解析 SKILL.md 的 YAML frontmatter 头部获取元数据，剩余部分作为执行正文。</p>
     *
     * @param file SKILL.md 文件路径
     * @return 解析成功返回 Skill 对象，读取失败返回 null
     */
    private Skill loadSkillFromFile(Path file) {
        try {
            String content = Files.readString(file, StandardCharsets.UTF_8);

            // 解析md元数据
            Pattern pattern = Pattern.compile("^---\\n(.*?)\\n---\\n\\n(.*)$", Pattern.DOTALL);
            Matcher matcher = pattern.matcher(content);
            //Matcher 必须先调 find()（或 matches()）执行匹配，才能用 group() 取捕获组
            // 之前直接调 matcher.group(1)，匹配从未执行，必然抛 No match found。
            //  现在加了 if (!matcher.find()) 做格式校验，不匹配时打 warn 日志并返回 null，不会崩。
            if (!matcher.find()) {
                logger.warn("SKILL.md 格式不匹配: {}", file);
                return null;
            }

            String frontmatter = matcher.group(1);
            String skillContent = matcher.group(2);

            Skill skill = new Skill();
            skill.setContent(skillContent);
            skill.setCreatedAt(Instant.EPOCH); // 默认值，防止 NPE
            skill.setUpdatedAt(Instant.EPOCH);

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
     * <b>查询</b>: 按名称加载技能，用户目录优先于内置目录。
     *
     * <p>查找顺序：先查 {@code ~/.skhermes/skills/{name}/SKILL.md}，
     * 未找到再查项目内置 {@code skills/{name}/SKILL.md}。</p>
     *
     * @param name 技能名称
     * @return 找到返回 Skill 对象，未找到返回 null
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
     * <b>查询</b>: 按关键词搜索技能，匹配名称、描述、标签和正文。
     *
     * @param query 搜索关键词（大小写不敏感）
     * @return 匹配的技能列表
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
     * <b>更新</b>: 更新已有技能的内容，版本号自增 1。
     *
     * <p>更新原因和时间戳记录到 {@code metadata} 的
     * {@code last_patch_reason} 和 {@code last_patch_time} 字段。</p>
     *
     * @param name    技能名称
     * @param content 新的技能内容
     * @param reason  更新原因（用于审计追溯）
     * @return true 更新成功，false 技能不存在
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
     * <b>删除</b>: 删除指定技能及其整个目录（含所有子文件和子目录）。
     *
     * @param name 技能名称
     * @return true 删除成功，false 技能不存在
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


    /**
     * 递归删除目录及其所有内容。
     * <p>{@link #deleteSkill(String)}的下游实现</p>
     * @param dir 要删除的目录路径
     * @throws IOException 遍历目录失败时抛出
     */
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
     * <b>统计</b>: 记录技能使用次数，usage_count +1 并更新 last_used 时间戳。
     *
     * <p>失败时静默忽略（仅 debug 级别日志），不影响主流程。</p>
     *
     * @param name 技能名称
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
