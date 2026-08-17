# Agent 适配器与运行时注册表

> 一句话：Open Design 不为每个 CLI 写一套执行类，而是用 `RuntimeAgentDef` 声明差异，再让公共执行器处理重复的检测、启动和生命周期工作。  
> 资料基线：Open Design `main` 分支，核对日期 2026-08-08。

## 先理解两个角色

- **Runtime Definition**：一份数据契约，回答“这个 CLI 叫什么、怎么检测、怎么启动、输出什么格式、支持什么能力”。
- **公共执行器**：读取 definition，真正负责查找二进制、创建进程、传 Prompt、解析输出、取消和清理。

如果把每个 Agent 都实现成独立 `run()` 类，检测、超时、错误映射和进程清理会复制很多次。声明式定义把变化收口在数据层。

## RuntimeAgentDef 包含什么

当前类型位于 `apps/daemon/src/runtimes/types.ts`，核心字段可以分组理解：

```text
身份：id、name、bin、fallbackBins
探测：versionArgs、helpArgs、authProbe
模型：fallbackModels、listModels、fetchModels、reasoningOptions
调用：buildArgs、promptViaStdin、promptViaFile、promptInputFormat
输出：streamFormat、eventParser
能力：supportsImagePaths、capabilityFlags、mcpDiscovery
会话：resumesSessionViaCli、capturesSessionIdFromStream、ACP load
安全与成本：env、maxPromptArgBytes、firstOutputTimeoutMs、inactivityTimeoutMs
```

很多字段是可选的，因为不同 CLI 的能力不对称。例如有的从 argv 读 Prompt，有的从 stdin 读，有的要求 daemon 创建临时 Prompt 文件；有的 CLI 自己维护会话，有的依赖 daemon 把历史重新拼进 Prompt。

## 注册、检测和调用

```mermaid
flowchart LR
    DEF[RuntimeAgentDef] --> REG[Registry]
    REG --> DET[检测 bin / version / auth]
    DET --> INFO[DetectedAgent]
    INFO --> UI[Agent 选择器]
    REG --> INV[公共 Invocation]
    INV --> SPAWN[spawn CLI]
    SPAWN --> PARSE[按 streamFormat 解析]
    PARSE --> EVENT[统一执行事件]
```

注册表既服务设置页面，也服务真正的 Chat 执行。检测后的公开信息不会暴露 `buildArgs` 等函数，只返回 Agent 名称、可用性、模型、路径、版本、认证状态和诊断信息。

## 一个简化的虚构定义

```ts
const demoAgent: RuntimeAgentDef = {
  id: 'demo',
  name: 'Demo CLI',
  bin: 'demo-agent',
  versionArgs: ['--version'],
  fallbackModels: [{ id: 'default', label: 'Default' }],
  buildArgs: (prompt) => ['run', '--jsonl', prompt],
  streamFormat: 'demo-jsonl',
  supportsImagePaths: false,
  inactivityTimeoutMs: 5 * 60_000,
};
```

真正实现还要处理 Prompt 长度、stdin、环境变量、认证和错误分类，但思路就是“definition 描述不同，执行器处理相同”。

## 新增 CLI 的两种难度

### 已有流协议

如果新 CLI 输出兼容现有 parser，只需：

1. 新增 definition。
2. 注册到 registry。
3. 补 definition、检测和参数测试。

### 新 wire format

如果 CLI 输出新 JSONL/ACP 格式，还要：

1. 新增 parser。
2. 将原始事件映射成统一 execution event。
3. 补合法、未知、错误和结束事件测试。
4. 更新 parser 类型和协议文档。

## 关键源码入口

- `apps/daemon/src/runtimes/types.ts`：`RuntimeAgentDef` 和检测结果类型。
- `apps/daemon/src/runtimes/registry.ts`：definition 注册表。
- `apps/daemon/src/runtimes/defs/`：各 CLI 的差异声明。
- `apps/daemon/src/runtimes/invocation.ts`：公共调用边界。
- `apps/daemon/src/runtimes/streams/`：流协议解析器。

## 与 Hermes 对比

| Open Design | sk-hermes |
|---|---|
| `RuntimeAgentDef` 描述外部 CLI | `ModelClient` 描述一个 OpenAI-compatible HTTP 后端 |
| 公共执行器 spawn 子进程 | `Agent` 直接循环调用模型和工具 |
| parser 统一不同 CLI 事件 | `ChatCompletionResponse` 统一模型响应 |
| 外部 CLI 可能自己保存会话 | Hermes 自己持有 canonical transcript |
| 能力通过 definition 声明 | 工具能力通过 `ToolRegistry` 暴露 |

Hermes 最适合新增一个并行抽象：

```java
interface AgentBackend {
    AgentRun run(AgentRequest request);
}
```

内置模型循环和外部 CLI 都实现这个接口，而不是把 `Agent` 全部替换掉。

## 可以转化的简历能力

- 声明式 Adapter 与 Registry 设计。
- 多运行时能力探测、认证状态和模型列表聚合。
- 将变化点与公共进程生命周期解耦。

## 自测问题

1. 为什么 `buildArgs` 不应该出现在 `/api/agents` 的公开 DTO 中？
2. `streamFormat` 和 `eventParser` 分别解决什么问题？
3. 一个 CLI 自己维护多轮会话时，daemon 为什么不能再次注入完整历史？

## 官方资料

- [Agent Adapters](https://github.com/nexu-io/open-design/blob/main/docs/agent-adapters.md)
- [Runtime types](https://github.com/nexu-io/open-design/blob/main/apps/daemon/src/runtimes/types.ts)
