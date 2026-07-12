# Hermes Skill 技能系统

## 概述

Skill 系统让 Agent 能够从成功会话中提取、存储和复用工作流模式。四个模块协作完成技能的本地 + 远程双层管理：

| 模块 | 职责 |
|---|---|
| `Skill` | 数据模型，描述一个可复用技能的结构 |
| `SkillManager` | 文件 I/O 层，负责本地技能的 CRUD 和持久化 |
| `SkillTool` | 本地工具封装层，将 SkillManager 暴露为 6 个 LLM 可调用的 function |
| `RemoteSkillTool` | 远程工具封装层，通过 SkillHubClient 管理远程仓库技能（6 个工具） |
| `SkillHubClient` | HTTP 客户端，与 clawhub.ai 通信（搜索/下载/安装/同步） |

### 双层技能体系

```
┌──────────────────────────────────────────────┐
│                 SkillTool                     │
│  本地技能 CRUD（skill_create/search/get/...）   │
│  → SkillManager.listSkills()                  │
│    先查 ~/.skhermes/skills/，再查内置 skills/   │
└──────────────────────────────────────────────┘
┌──────────────────────────────────────────────┐
│              RemoteSkillTool                  │
│  远程仓库管理（skill_install/search_remote/...） │
│  → SkillHubClient (clawhub.ai API)            │
│  搜索、下载 ZIP、解压、安装、更新、同步          │
└──────────────────────────────────────────────┘
        两者共用同一目录：
        ~/.skhermes/skills/
```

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

## 本地工具接口（SkillTool）

| 工具名 | 方法 | 说明 | 必需参数 |
|---|---|---|---|
| `skill_create` | `createSkill()` | 创建新技能 | name, description, content |
| `skill_search` | `searchSkills()` | 按关键词搜索 | query |
| `skill_get` | `getSkill()` | 按名称获取完整信息 | name |
| `skill_update` | `updateSkill()` | 更新技能内容（版本+1） | name, content, reason |
| `skill_delete` | `deleteSkill()` | 删除技能目录 | name |
| `skill_list` | `listSkills()` | 列出所有可用技能 | 无 |

## 远程工具接口（RemoteSkillTool）

| 工具名 | 方法 | 说明 | 必需参数 |
|---|---|---|---|
| `skill_install` | `installSkill()` | 从远程注册表安装技能 | skill_id |
| `skill_search_remote` | `searchRemoteSkills()` | 在远程注册表搜索技能 | query |
| `skill_update_remote` | `updateSkill()` | 更新已安装技能到最新版 | skill_id |
| `skill_uninstall` | `uninstallSkill()` | 卸载本地已安装的技能 | skill_id |
| `skill_list_installed` | `listInstalledSkills()` | 列出远程安装的技能目录名 | 无 |
| `skill_sync_all` | `syncAllSkills()` | 批量更新所有技能到最新版 | 无 |

> **注意**: `skill_list` 解析 SKILL.md 返回完整元数据（含 name、description、tags、version 等），还会查内置目录；`skill_list_installed` 只列文件夹名且仅查用户目录。推荐优先使用 `skill_list`。

## SkillHubClient — 远程仓库通信

**文件**: `http/SkillHubClient.java`

### API 端点

| 操作 | HTTP 请求 |
|---|---|
| 搜索 | `GET /api/v1/search?q={keyword}&limit={N}` |
| 下载 | `GET /api/v1/packages/{skillId}/download?version={X}` |

### 安装流程

```
skill_install(skillId, version)
  │
  ├─► 若本地已存在 → uninstall() 先卸载旧版
  ├─► GET /api/v1/packages/{skillId}/download
  ├─► 写入临时 ZIP 文件（FileChannel 零拷贝）
  ├─► ZipUtils.unzip() 解压到 ~/.skhermes/skills/{skillId}/
  └─► 删除临时 ZIP
```

### 搜索响应解析

API 返回 `{"results": [...]}`，每条含 `slug`、`displayName`、`summary`、`version`、`ownerHandle`、`score`。封装为 `SkillInfo` record：

```java
public record SkillInfo(
    String id,          // slug → skill_install 用的 skill_id
    String name,        // displayName
    String description, // summary
    String version,
    String author,      // ownerHandle
    double rating       // score
) {}
```

### 安全措施

- **目录穿越防护**: `uninstall()` 中 `targetDir.normalize().startsWith(skillsDir.normalize())`，拒绝 `../` 攻击
- **认证**: 通过环境变量 `SKILL_API_TOKEN` 传递 Bearer token
- **注册表地址**: 默认 `https://clawhub.ai/api/v1`，可通过 `SKILL_REGISTRY_URL` 覆盖

## Agent 启动时技能注入

**文件**: `agent/Agent.java` → `buildSkillsPrompt()`

Agent 启动时调用 `SkillManager.listSkills()` 加载所有已安装技能，将其 name、description、tags 格式化后注入 system prompt：

```markdown
## 已安装技能

以下是当前可用的技能，你可以通过 skill_get 查看完整内容，通过 skill_search 按关键词搜索：

- **ai-behavior-config**: AI助手行为配置模式  [标签: ai, behavior, tool-calling]
- **example-skill**: 一个示例技能  [标签: example, demo]
```

LLM 从对话一开始就知道有哪些技能，无需先调 `skill_list` 探查。没有技能时返回空字符串，不影响 prompt 结构。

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
         │
         ├─► skill_create（创建本地技能 → SKILL.md）
         └─► skill_install（从远程仓库安装现成技能）
                │
                ▼
         下次会话 Agent 启动
           → buildSkillsPrompt() 注入技能列表到 system prompt
           → LLM 从第一轮对话就知道有哪些技能
                │
                ▼
         Agent 调用 skill_get / skill_search 匹配技能
           → recordUsage() 记录使用次数
           → skill_update() 持续改进本地技能
           → skill_update_remote() 从远程拉取新版
           → skill_sync_all() 批量更新全部技能
```

## 相关类

| 类 | 包路径 |
|---|---|
| `Skill` | `com.skcto.hermes.bean.Skill` |
| `SkillManager` | `com.skcto.hermes.manager.SkillManager` |
| `SkillTool` | `com.skcto.hermes.tool.SkillTool` |
| `RemoteSkillTool` | `com.skcto.hermes.tool.RemoteSkillTool` |
| `SkillHubClient` | `com.skcto.hermes.http.SkillHubClient` |
| `ZipUtils` | `com.skcto.hermes.utils.ZipUtils` |
| `KnowledgeExtractor` | `com.skcto.hermes.extract.KnowledgeExtractor` |
| `Agent` | `com.skcto.hermes.agent.Agent` |
