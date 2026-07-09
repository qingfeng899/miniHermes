package com.skcto.hermes.bean;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * <h3>技能（Skill）数据模型</h3>
 *
 * <p>表示一个可复用的工作流模式，由 Agent 从成功会话中提取而来。
 * 每个 Skill 以 SKILL.md 文件的形式存储在磁盘上，使用 YAML frontmatter
 * 记录元数据，正文为技能的执行指令。</p>
 *
 * <h3>存储结构</h3>
 * <pre>
 * skills/{name}/
 * ├── SKILL.md          ← 技能主文件（frontmatter + 正文）
 * ├── references/       ← 参考文档
 * ├── scripts/          ← 辅助脚本
 * └── assets/           ← 资源文件
 * </pre>
 *
 * <h3>版本管理</h3>
 * <p>每次更新时 {@code version} 自增 1，更新原因记录在
 * {@code metadata.last_patch_reason} 中。</p>
 *
 * @see com.skcto.hermes.manager.SkillManager
 */
public class Skill {
    /** 技能名称（唯一标识，小写字母+连字符） */
    private String name;
    /** 一句话描述技能用途 */
    private String description;
    /** 技能执行指令正文（Markdown 格式） */
    private String content;
    /** 分类标签 */
    private List<String> tags = new ArrayList<>();
    /** 扩展元数据（如 last_used、last_patch_reason 等） */
    private Map<String, Object> metadata = new HashMap<>();
    /** 首次创建时间 */
    private Instant createdAt;
    /** 最后更新时间 */
    private Instant updatedAt;
    /** 版本号，从 1 开始，每次更新自增 */
    private int version = 1;
    /** 使用次数计数器 */
    private int usageCount = 0;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public List<String> getTags() {
        return tags;
    }

    public void setTags(List<String> tags) {
        this.tags = tags;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public int getVersion() {
        return version;
    }

    public void setVersion(int version) {
        this.version = version;
    }

    public int getUsageCount() {
        return usageCount;
    }

    public void setUsageCount(int usageCount) {
        this.usageCount = usageCount;
    }
}
