# Open Design 与 Hermes 架构对比

> 一句话：Open Design 更像“多 Agent 设计编排平台”，Hermes 更像“自己掌握模型、工具、上下文和学习流程的 Agent Runtime”；最佳路线是互相借鉴，不是互相替换。  
> 对比基线：Open Design `main` 与当前 sk-hermes 源码，核对日期 2026-08-08。

## 总体对比

| 维度 | Open Design | sk-hermes |
|---|---|---|
| 核心定位 | 设计编排、文件交付和预览平台 | Java AI Agent 框架和运行时 |
| Agent loop | 委托给外部 Coding Agent CLI | `Agent.processUserMessage` 自己驱动 |
| 模型接入 | Runtime Definition + CLI 认证 | `ModelClient` 调 OpenAI-compatible API |
| 工具系统 | 外部 CLI 工具、MCP、内容 staging | `ToolRegistry`、ToolEntry 和 handler |
| 上下文 | 主要由 CLI 管理，宿主管理项目/会话 | canonical transcript + ContextManager |
| 流式协议 | stdout/JSONL/ACP → AgentEvent → SSE | 完整 ChatCompletionResponse 为主 |
| Skill | 目录包、动态扫描、assets/references | SkillManager 和本地 Skill 数据 |
| 持久化 | SQLite + 项目文件 | Session JSON + checkpoint |
| 交付物 | HTML、PPT、文档、图片、视频等文件 | assistant 回复、工具结果、记忆和 Skill |
| 平台入口 | Web、Desktop、od CLI、MCP | picocli、终端、飞书 |

## Open Design 的优势

1. 不重复实现所有强 Agent 已经具备的工具和推理能力。
2. 新 CLI 可以通过 definition 和 parser 接入。
3. HTTP/SSE、SQLite、workspace 和 preview 形成完整产品闭环。
4. Skill、Template、System、Craft 的内容边界清楚。
5. 文件产物天然适合设计、导出和版本控制。

## Hermes 的优势

1. 模型、工具、消息顺序和上下文全部可控，适合教学和定制。
2. Java 类型直接表达 ToolCall、Session、checkpoint 和学习副作用。
3. 不依赖用户安装多个 CLI，部署边界更简单。
4. canonical transcript 与非破坏性压缩可以保证会话数据完整。
5. Memory、Skill、Trajectory、KnowledgeExtractor 可以深度联动。

## Hermes 应优先借鉴什么

### 1. 声明式 Runtime Adapter

不要把所有外部 Agent CLI 特判都塞进 `Agent`。未来可以设计：

```java
record RuntimeAgentDef(
        String id,
        List<String> executableCandidates,
        RuntimeCapabilities capabilities,
        InvocationBuilder invocation,
        EventParser parser) {}
```

它应与当前内置 `ModelClient` 后端并存，而不是替换。

### 2. 统一 AgentEvent

把 CLI、飞书和未来 Web 所需状态统一成：

```text
RunStarted
TextDelta
ToolCallStarted
ToolCallCompleted
ContextCompacted
PermissionRequested
RunFailed
RunCompleted
```

这样展示层不再解析 `ModelMessage` 内部细节。

### 3. Skill 目录包

从单个 Skill 对象演进为：

```text
skill-name/
├── SKILL.md
├── assets/
├── references/
└── scripts/
```

加载时验证，运行时只注入被选择的 Skill，避免系统 Prompt 不断膨胀。

### 4. local-first 安全边界

为外部 CLI 和文件工具统一定义：工作目录、环境变量白名单、路径 containment、超时、取消和日志脱敏。

## 不应该照搬什么

- 不必为了“架构先进”把简单 Session 全部迁移到 SQLite。
- 不必复制 Next.js、Electron 和 iframe，如果 Hermes 仍以 CLI/飞书为主。
- 不要提前维护几十个 CLI definition；先接一个真实使用的后端。
- 不要把所有 Design System 和 Template 语义塞进通用 Agent 核心。
- 不要让外部 Runtime 绕过 Hermes 当前的权限、日志和持久化边界。

## 适合后续 OpenSpec 的变更

以下名称只是候选，不在本笔记中实施：

```text
add-agent-event-protocol
add-external-runtime-adapter
package-skills-as-directories
add-runtime-execution-boundary
add-web-sse-agent-surface
```

推荐顺序：

```mermaid
flowchart LR
    E[统一 AgentEvent] --> B[抽象 AgentBackend]
    B --> R[接入一个外部 Runtime]
    E --> W[CLI/飞书统一消费]
    R --> S[补安全与取消]
    S --> UI[再考虑 Web/SSE]
```

先做事件协议，因为它能同时改善现有 CLI、飞书和未来 Runtime；然后抽象后端，接入一个真实 CLI 验证，而不是一开始设计万能框架。

## 关键 Hermes 源码入口

- `agent/Agent.java`：模型—工具循环和 canonical transcript。
- `http/ModelClient.java`：OpenAI-compatible HTTP 边界。
- `tool/ToolRegistry.java`：工具注册和分发。
- `compress/ContextManager.java`：非破坏性请求上下文。
- `manager/SessionManager.java`：会话持久化。

## 可以转化的简历能力

只有真正完成实现后，才可以描述：

- 抽象内置模型与外部 Coding Agent CLI 的双后端架构。
- 统一多平台 AgentEvent，并支持流式状态和取消。
- 将 Skill 演进为可验证、可携带资源的目录协议。
- 建立外部进程和文件工具的 local-first 安全边界。

## 自测问题

1. 为什么 AgentEvent 应该先于 Web UI 开发？
2. 哪些情况下 Hermes 才真正需要 SQLite？
3. 外部 CLI Runtime 如何避免绕过 Hermes 权限控制？

## 参考资料

- [Open Design Architecture](https://github.com/nexu-io/open-design/blob/main/docs/architecture.md)
- [Open Design Agent Adapters](https://github.com/nexu-io/open-design/blob/main/docs/agent-adapters.md)
- [Hermes Agent](../guide/03-agent-runtime.html)
- [Hermes Context Management](../guide/05-context-management.html)
