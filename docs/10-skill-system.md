# Hermes Skill 技能系统

## 概述

Skill 系统让 Agent 能够从成功会话中提取、存储和复用工作流模式。三个模块协作完成技能的全生命周期管理：

| 模块 | 职责 |
|---|---|
| `Skill` | 数据模型，描述一个可复用技能的结构 |
| `SkillManager` | 文件 I/O 层，负责技能的 CRUD 和持久化 |
| `SkillTool` | 工具封装层，将 SkillManager 暴露为 6 个 LLM 可调用的 function |

## 完整流程

```
[会话结束]
     │
     ▼
KnowledgeExtractor.onSessionEnd()
     │
     ├──→ 提取洞察 (insights)
     └──→ 识别技能候选 (skillCandidate)
              │
              │  条件：工具调用 >= 3、用户消息 >= 2、总消息 >= 6
              ▼
         Agent 调用 skill_create ──→ SkillManager.createSkill()
              │                            │
              │                            ├── 创建目录结构
              │                            ├── 写入 SKILL.md
              │                            └── 返回 Skill 对象
              ▼
         后续会话中 Agent 调用 skill_search / skill_get 查找并复用
```

## 文件存储结构

```
~/.skhermes/skills/          ← 用户技能（优先级高）
skills/                      ← 内置技能（项目自带）
└── {name}/
    ├── SKILL.md             ← 技能主文件
    ├── references/          ← 参考文档
    ├── scripts/             ← 辅助脚本
    └── assets/              ← 资源文件
```

### SKILL.md 格式

```markdown
---
name: example-skill
description: 一个示例技能
version: 1
created_at: 2026-07-08T12:00:00Z
updated_at: 2026-07-08T12:00:00Z
tags: [example, demo]
usage_count: 0
---

这里是技能的执行指令正文（Markdown 格式）。
Agent 调用此技能时会读取这段内容作为执行指引。
```

## 优先级规则

用户技能（`~/.skhermes/skills/`）优先于内置技能（`skills/`）：

1. `listSkills()` — 先加载用户技能，再加载内置技能；同名技能以用户版本为准
2. `loadSkill(name)` — 先查用户目录，未找到再查内置目录
3. `createSkill()` — 始终写入用户目录

## SkillManager 主要对外方法

SkillManager 对外暴露 7 个 public 方法，覆盖技能的完整生命周期：

### 创建

`createSkill(name, description, content, tags, metadata)` → `Skill`

- 名称自动转为安全格式（小写，非法字符 → `_`）
- 创建 `{name}/` 目录 + `references/`、`scripts/`、`assets/` 子目录
- 生成 SKILL.md（YAML frontmatter + 正文）
- version 初始为 1，usageCount 为 0
- 失败返回 null

### 查询

`loadSkill(name)` → `Skill`

- 先查 `~/.skhermes/skills/{name}/SKILL.md`
- 未找到再查内置 `skills/{name}/SKILL.md`
- 都没找到返回 null

`listSkills()` → `List<Skill>`

- 合并用户目录 + 内置目录结果
- 同名技能以用户版本为准（用户先入，内置被跳过）
- 按更新时间倒序排列

`searchSkills(query)` → `List<Skill>`

- 匹配范围：名称、描述、标签、正文
- 大小写不敏感
- 内部调用 `listSkills()` 后过滤

### 更新

`updateSkill(name, content, reason)` → `boolean`

- 加载已有技能，找不到返回 false
- 替换 content，version +1
- 记录 `last_patch_reason` 和 `last_patch_time` 到 metadata
- 覆盖写入 SKILL.md

### 删除

`deleteSkill(name)` → `boolean`

- 递归删除整个 `{name}/` 目录
- 仅删除用户技能目录下的内容

### 统计

`recordUsage(name)` → `void`

- usageCount +1
- 更新 `metadata.last_used` 时间戳
- 失败静默忽略（不抛异常）

## 6 个工具接口

| 工具名 | 方法 | 说明 | 必需参数 |
|---|---|---|---|
| `skill_create` | `createSkill()` | 创建新技能 | name, description, content |
| `skill_search` | `searchSkills()` | 按关键词搜索 | query |
| `skill_get` | `getSkill()` | 按名称获取完整信息 | name |
| `skill_update` | `updateSkill()` | 更新技能内容（版本+1） | name, content, reason |
| `skill_delete` | `deleteSkill()` | 删除技能目录 | name |
| `skill_list` | `listSkills()` | 列出所有可用技能 | 无 |

## Skill 数据模型

| 字段 | 类型 | 说明 |
|---|---|---|
| `name` | String | 唯一标识，自动转为小写+安全字符 |
| `description` | String | 一句话描述 |
| `content` | String | Markdown 格式的执行指令 |
| `tags` | List\<String\> | 分类标签 |
| `metadata` | Map\<String, Object\> | 扩展元数据（last_used、last_patch_reason 等） |
| `createdAt` | Instant | 创建时间 |
| `updatedAt` | Instant | 最后更新时间 |
| `version` | int | 版本号，从 1 开始 |
| `usageCount` | int | 使用次数 |

## 版本管理

每次 `updateSkill()` 时：
- `version` 自增 1
- `metadata.last_patch_reason` 记录更新原因
- `metadata.last_patch_time` 记录更新时间

每次 `recordUsage()` 时：
- `usageCount` 自增 1
- `metadata.last_used` 记录使用时间

## 自进化链路

```
对话会话 → KnowledgeExtractor（识别模式）
         → skill_create（创建技能）
         → SKILL.md（持久化）
         → 下次会话 system prompt 注入技能列表
         → Agent 调用 skill_get/skill_search 匹配技能
         → recordUsage()（记录使用）
         → skill_update()（持续改进）
```

## 相关类

| 类 | 包路径 |
|---|---|
| `Skill` | `com.skcto.hermes.bean.Skill` |
| `SkillManager` | `com.skcto.hermes.manager.SkillManager` |
| `SkillTool` | `com.skcto.hermes.tool.SkillTool` |
| `KnowledgeExtractor` | `com.skcto.hermes.extract.KnowledgeExtractor` |
