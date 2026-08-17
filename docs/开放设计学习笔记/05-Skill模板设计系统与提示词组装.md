# Skill、模板、设计系统与提示词组装

> 一句话：Open Design 把“做什么”“产物按什么协议生成”“长什么样”“通用质量规则”拆成独立内容包，在每次请求前扫描、解析、暂存并组合给 Agent。  
> 资料基线：Open Design `main` 分支，核对日期 2026-08-08。

## 五个容易混淆的概念

| 概念 | 负责什么 | 典型内容 |
|---|---|---|
| Skill | 执行任务时可复用的专业能力 | 搜索、图片处理、素材获取、审查流程 |
| Design Template | 最终产物类型和渲染流程 | Web、PPT、文档、视频的输出契约 |
| Design System | 品牌视觉和组件规则 | Token、颜色、字体、组件、语气 |
| Plugin | 可安装、可版本化的扩展集合 | Skills、模板、系统或工具的组合包 |
| Craft | 与品牌无关的质量要求 | 对齐、层级、密度、可访问性等原则 |

Skill 和 Design Template 都可能使用 `SKILL.md`，但它们不是同一注册表：Skill 是功能能力，Template 是渲染协议。用同一种文件格式不等于同一种产品含义。

## 请求时注册表

当前架构不是后台 watcher 持续维护三目录缓存，而是在请求 API 时扫描内容根：

```text
Skills:
  ~/.opendesign/skills
  <project>/skills
  <repo>/skills

Design Templates:
  ~/.opendesign/design-templates
  <project>/design-templates
  <repo>/designs/templates

Design Systems:
  ~/.opendesign/design-systems
  <repo>/designs/systems
```

用户或项目内容排在内置内容之前，便于覆盖和扩展。请求时扫描也避免“磁盘已经变化但后台 watcher 状态没同步”的双重真相。

## SKILL.md 的最小结构

```markdown
---
name: java-agent-review
version: 1.0.0
description: 分析 Java Agent 架构
---

# 工作步骤

1. 找到入口和模型客户端。
2. 识别工具、上下文和持久化边界。
3. 生成结构化架构报告。
```

真实仓库还会验证目录结构、frontmatter、资源引用和软链接边界。`assets/` 放直接使用的资源，`references/` 放需要按需阅读的资料。

## 为什么要 staging

外部 CLI 不应该直接依赖 Open Design 仓库内部路径。Chat 启动前，daemon 会把选中的内容包物化到项目工作目录中的 `.od/`：

```text
.od/
├── skills/<slug>/
├── design-templates/<slug>/
├── design-systems/<slug>/
└── crafts/<slug>/
```

然后根据不同 Agent 的发现规则创建 `.claude/skills`、`.agents/skills` 等兼容入口。这样 CLI 只看到当前项目明确选中的能力，同时资源路径在 Prompt 和文件系统里都可解释。

## Prompt 怎样组合

不要把它想成随意字符串拼接。运行前需要把稳定层次组合起来：

```mermaid
flowchart TD
    B[基础系统规则] --> P[最终 Prompt]
    T[Design Template] --> P
    S[功能 Skill] --> P
    D[Design System] --> P
    C[Craft 质量规则] --> P
    H[项目与对话上下文] --> P
    U[用户请求] --> P
    P --> A[Agent CLI]
```

对于简单 Skill 协议，可以理解成：基础系统 Prompt + 选中的 `SKILL.md` + 用户请求。完整设计运行还会加入模板、设计系统、Craft、项目元数据和附件，但每种内容都有独立来源和职责。

## 关键源码入口

- `docs/skills-protocol.md`：内容根、扫描和 staging 的权威说明。
- `apps/daemon/src/services/chat-content-registry.ts`：请求时注册表。
- `apps/daemon/src/prompts/`：Prompt 组合。
- `skills/`：内置功能 Skill。
- `designs/templates/` 与 `designs/systems/`：模板和设计系统。

## 与 Hermes 对比

| Open Design | sk-hermes |
|---|---|
| 文件协议 + 请求时扫描 | `SkillManager` 管理本地 Skill 数据 |
| Skill 带 assets/references | Skill 目前更偏文本定义 |
| 运行前 staging 到项目 `.od/` | 直接把 Skill 内容加入 Agent Prompt 或工具 |
| Template、System、Craft 分层 | 主要使用统一系统 Prompt 和 Skill 指导 |
| 对不同 CLI 建兼容发现路径 | 面向单一 Hermes Agent Runtime |

Hermes 最值得借鉴的是把 Skill 从一个 POJO 升级为目录包：`SKILL.md + assets + references + scripts`，加载时验证，运行时只暴露被选择的内容，不要一次把全部 Skill 文本塞进系统 Prompt。

## 可以转化的简历能力

- 文件化 Skill 协议和动态注册表。
- Prompt 分层组合与资源 staging。
- 用户扩展优先、内置默认兜底的内容覆盖机制。

## 自测问题

1. Skill 与 Design Template 都使用 `SKILL.md`，为什么仍要分开 API？
2. 为什么要把内容暂存进项目 `.od/`，而不是让 CLI 读取仓库绝对路径？
3. 请求时扫描相较后台 watcher 的主要优点是什么？

## 官方资料

- [Skills Protocol](https://github.com/nexu-io/open-design/blob/main/docs/skills-protocol.md)
- [Built-in Skills](https://github.com/nexu-io/open-design/tree/main/skills)
- [Designs](https://github.com/nexu-io/open-design/tree/main/designs)
