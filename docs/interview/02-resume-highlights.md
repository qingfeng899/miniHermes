# 02 - sk-hermes 项目技术亮点与简历表达

## 1. 项目定位

`sk-hermes` 是一个使用 **Java 21** 开发的本地 LLM Agent CLI 应用，围绕 OpenAI-compatible Chat Completion 协议实现了：

- 多轮模型推理与 Function Calling 工具闭环；
- 本地工具与 MCP 远程工具统一注册、发现和调用；
- 非破坏性上下文压缩与结构化 checkpoint；
- SQLite 会话持久化、严格恢复、旧 JSON 无损迁移和 FTS5 搜索；
- Checkpoint v2 摘要质量门禁；
- 带来源证据、默认不生效的学习候选。

项目的重点不是简单封装一次 LLM HTTP 请求，而是处理 Agent 长时间运行时的工程问题：**工具协议完整性、上下文窗口、状态持久化、失败降级和跨平台会话隔离**。

---

## 2. 一句话介绍

> 基于 Java 21 实现可恢复的 LLM Agent Runtime，支持 Function Calling、MCP、SQLite 会话搜索和非破坏性上下文压缩，通过 Turn 原子边界、Checkpoint v2 质量门禁和事务化搜索投影保证长对话连续性与失败安全。

更短的版本：

> Java 21 LLM Agent：支持多轮工具调用、MCP、结构化上下文压缩、会话持久化和长期记忆。

---

## 3. 核心执行链路

```text
用户输入
  ↓
Agent.processUserMessage()
  ↓
ContextManager.assemble() 组装本次模型上下文
  ↓
ModelClient.chatCompletion()
  ↓
模型返回 assistant 文本或 tool_calls
  ├─ assistant 文本 → 保存会话并返回
  └─ tool_calls
       ↓
     ToolRegistry.dispatch()
       ↓
     tool result 追加到完整 transcript
       ↓
     再次组装上下文并请求模型
```

`Agent` 是运行时编排器，`ContextManager` 负责上下文预算和压缩，`ToolRegistry` 负责工具分发，`ModelClient` 负责协议序列化与 HTTP 通信。

---

# 4. 技术亮点

## 4.1 多轮 Agent 与工具调用闭环

实现 OpenAI-compatible Function Calling 协议闭环：

```text
user
  ↓
assistant(tool_calls)
  ↓
tool result
  ↓
assistant(tool_calls 或最终文本)
```

关键处理：

- 将注册工具转换成模型可识别的 `tools` JSON Schema；
- 解析模型返回的 `function.name` 和 `function.arguments`；
- 通过 `ToolRegistry` 按工具名分发调用；
- assistant 的 `tool_calls` 必须先进入 transcript，再追加匹配的 `role=tool` 消息；
- 一个用户 Turn 可以经历多轮模型调用和工具执行；
- 使用 `maxToolRounds` 防止模型无限调用工具。

**关键代码：**

- `agent/Agent.java`
- `tool/ToolRegistry.java`
- `bean/ModelMessage.java`
- `bean/ToolCall.java`
- `http/ModelClient.java`

**简历表达：**

> 实现 OpenAI Function Calling 多轮执行引擎，完成“模型推理—工具分发—结果回填—再次推理”闭环，并通过工具调用轮次限制和协议顺序校验避免无限调用及非法 tool 消息。

---

## 4.2 非破坏性上下文压缩

这是项目中最值得重点讲的部分。

### 4.2.1 要解决的问题

长对话会逐渐超过模型 context window。简单按消息数截断会带来三个问题：

1. 直接修改历史后，原始消息无法恢复和审计；
2. 可能把 assistant `tool_calls` 与对应的 tool result 拆开；
3. 摘要失败时容易清空历史或把错误摘要提交为正式状态。

Hermes 将两种数据彻底分离：

| 数据 | 作用 | 是否允许被压缩覆盖 |
|---|---|---:|
| Canonical transcript | 完整 user、assistant、tool 协议记录 | 不允许 |
| Model request context | 本次真正发送给模型的临时消息视图 | 允许重新装配 |

核心原则：

> **压缩只改变本次发送给模型的视图，不改变完整会话事实。**

### 4.2.2 核心组件

| 组件 | 职责 |
|---|---|
| `ContextManager` | Token 预算、压缩触发、候选校验和请求装配 |
| `TurnGrouper` | 按完整 Turn 分组，验证 tool call/result 顺序 |
| `ConversationTurn` | 保存 Turn 消息以及 completed、protocolValid 状态 |
| `ContextCheckpoint` | 保存结构化旧会话状态和覆盖位置 |
| `CheckpointSummarizer` | checkpoint 摘要策略接口 |
| `CompressionService` | 调用 LLM 生成结构化 checkpoint 的默认实现 |
| `TokenEstimator` | Token 估算策略接口 |
| `CharacterTokenEstimator` | 默认字符级保守估算实现 |
| `ContextAssemblyResult` | 返回本次临时消息列表、预算和 checkpoint |

### 4.2.3 Turn 原子边界

Hermes 不按单条消息压缩，而是先按完整 Turn 分组。

普通 Turn：

```text
user
assistant 最终回复
```

工具 Turn：

```text
user
assistant(tool_calls)
tool result
assistant 最终回复
```

只有同时满足以下条件，Turn 才能进入 checkpoint：

- 已经出现最终 assistant 回复；
- 所有 `tool_call_id` 都有且只有一个匹配结果；
- 工具调用协议有效；
- 不属于当前 active Turn；
- 不在最近 Turn 保护窗口中。

这避免了模型收到孤立的 tool 消息而产生协议错误。

### 4.2.4 结构化 ContextCheckpoint

旧 completed Turns 不会被压成一段无法校验的随意文本，而是生成结构化状态：

```text
goal
facts
decisions
constraints
completedActions
openQuestions
userPreferences
importantToolResults
```

Checkpoint 还保存程序控制字段：

- `schemaVersion`：结构版本；
- `coveredThroughMessageId`：已覆盖到的最后一条消息；
- `sourceDigest`：源消息 SHA-256 指纹；
- `estimatedTokens`：摘要文本估算大小；
- `createdAt`：创建时间。

正常聊天模型不会直接接收这些控制字段。`ContextCheckpoint.toContextBlock()` 只把语义状态转换成：

```text
<conversation_checkpoint version="2">
goal: ...
facts: [...]
decisions: [...]
constraints: [...]
open_questions: [...]
</conversation_checkpoint>
```

然后追加到 system message 中。

### 4.2.5 Token 预算模型

输入预算不是简单使用 `max_tokens`，而是显式扣除输出和工具开销：

```text
inputBudget
= model.context_window
- model.max_output_tokens
- context.safety_tokens
- toolDefinitionsTokens
```

之后计算：

```text
triggerBudget = inputBudget × context.trigger_ratio
targetBudget  = inputBudget × context.target_ratio
```

- 超过 `triggerBudget` 才尝试生成新 checkpoint；
- `targetBudget` 是压缩后的期望值；
- `inputBudget` 是最终硬限制。

默认 `CharacterTokenEstimator` 使用序列化字符数做保守估算，接口可以替换为模型专用 tokenizer。

### 4.2.6 Checkpoint 两阶段提交

生成 checkpoint 时不会立即覆盖旧状态，而是先生成 candidate：

```text
旧 checkpoint
+ 新增 completed Turns
  ↓
CompressionService
  ↓
候选 ContextCheckpoint
```

提交前校验：

1. schema version 正确；
2. `coveredThroughMessageId` 与本次压缩边界一致；
3. `sourceDigest` 与源消息指纹一致；
4. checkpoint 至少包含一项有效状态；
5. 摘要过程没有修改源消息；
6. 使用候选重新组装后不超过硬预算。

全部通过后才执行候选替换，可以概括为：

```text
生成 candidate → 校验 candidate → 原子提交 checkpoint
```

### 4.2.7 模型请求如何组装

`ContextManager` 最终构造：

```text
system prompt
+ conversation checkpoint
+ checkpoint 覆盖位置之后的 recent completed Turns
+ 当前 active Turn
```

对应调用：

```java
ContextAssemblyResult context = contextManager.assemble(
    conversationHistory,
    buildSystemPrompt(),
    toolDefinitions
);

modelClient.chatCompletion(
    context.messages(),
    toolDefinitions,
    false
);
```

Checkpoint 不是独立的 API 参数，而是作为带明确标签的派生状态追加到 system message。完整 transcript 仍保留在 `Agent` 和 Session 中。

### 4.2.8 非破坏性失败降级

摘要模型超时、返回非法 JSON 或候选校验失败时：

- 不修改 canonical transcript；
- 不覆盖旧 checkpoint；
- 从本次请求中整组省略最早的 completed Turn；
- active Turn 和工具调用 bundle 始终保留；
- 如果 system prompt 与 active Turn 本身仍然超预算，抛出受控的 `ContextWindowExceededException`。

这使压缩失败从“数据丢失问题”降级为“本轮上下文不足问题”。

### 4.2.9 持久化和重启连续性

Session 分开保存：

```text
transcript = 完整原始协议消息
checkpoint = 当前结构化派生状态
```

`coveredThroughMessageId` 用于重启后确定哪些消息已经被 checkpoint 覆盖；如果覆盖 ID 无法在 transcript 中找到，系统采用安全策略重新包含原始消息，而不是盲目删除。

### 4.2.10 上下文压缩的项目价值

这一设计体现的不只是“节省 Token”，还包括：

- 权威数据和派生缓存分离；
- 工具协议原子边界；
- 策略接口与默认实现解耦；
- 候选状态两阶段校验；
- 摘要失败时的非破坏性降级；
- Session 重启后的上下文连续性。

**关键代码：**

- `compress/ContextManager.java`
- `compress/TurnGrouper.java`
- `compress/CheckpointSummarizer.java`
- `compress/CompressionService.java`
- `bean/ContextCheckpoint.java`
- `bean/Session.java`

**专项测试：**

- `ContextManagerTest`
- `TurnGrouperTest`
- `ContextRestartTest`
- `SessionManagerPersistenceTest`
- `ContextConfigurationTest`

### 4.2.11 简历表达

一句话版本：

> 设计非破坏性上下文压缩机制，通过完整 transcript、Turn 原子边界和结构化 checkpoint 控制长对话 Token，并在摘要失败时保证原始历史与工具调用链不受影响。

偏技术版本：

> 设计并实现长对话上下文管理模块：按完整 Turn 保护 assistant/tool 协议链，将旧 completed Turns 增量合并为结构化 checkpoint，并通过覆盖 ID、源消息 SHA-256 指纹和硬预算进行候选校验，实现失败安全降级与 Session 重启恢复。

偏架构版本：

> 将 canonical transcript 与 model request context 解耦，采用“结构化 checkpoint + recent window + active Turn”动态组装模型输入，避免原地压缩导致的数据丢失，并通过策略接口支持摘要器和 tokenizer 的可替换实现。

---

## 4.3 MCP 工具网关

基于 MCP SDK 接入远程工具服务器，使 Agent 可以动态发现和调用外部能力。

实现内容：

- 支持通过 `MCP_SERVER_N_NAME`、`MCP_SERVER_N_URL` 环境变量发现服务器；
- 支持运行时通过 `mcp_add_server` 添加服务器；
- 提供服务器列表、工具发现、工具调用和连接关闭能力；
- 按 server 名缓存复用 `McpSyncClient`；
- 同一服务器共享连接，使有状态远程工具可以跨调用保持上下文；
- 将 MCP 工具结果统一回填为 Agent 的 tool message。

内置管理工具：

- `mcp_list_servers`
- `mcp_list_tools`
- `mcp_call`
- `mcp_add_server`
- `mcp_close_server`

**关键代码：**`tool/MCPTool.java`

**简历表达：**

> 基于 MCP SDK 实现远程工具网关，支持服务器动态注册、工具发现与代理调用，并按 server 复用客户端连接，为浏览器等有状态工具保留跨调用上下文。

---

## 4.4 会话持久化与兼容恢复

Session 不只保存文本内容，还保存完整模型协议字段：

- message ID；
- role 和 content；
- assistant `tool_calls`；
- tool `tool_call_id`；
- timestamp；
- ContextCheckpoint；
- 平台和用户元数据。

持久化层支持：

- 新旧 `transcript/messages` 字段兼容读取；
- 旧消息缺少 ID 时生成稳定的 legacy ID；
- transcript 与 checkpoint 分离保存；
- 使用 SQLite 事务同时更新 Session 聚合、逐条消息投影和 FTS5 索引；
- 保存失败时三者一起回滚，恢复状态与搜索结果不会分叉；
- 旧 Session JSON 幂等导入 SQLite，成功后也保留源文件；
- `session_search` 支持中文 trigram 子串、短查询 LIKE 回退和 session 过滤。

**关键代码：**

- `bean/Session.java`
- `manager/SessionManager.java`

**简历表达：**

> 使用 SQLite 事务化持久化协议完整的 Session 聚合、消息查询投影和 FTS5 索引，支持严格恢复、旧 JSON 无损迁移及中文历史搜索，并通过故障注入验证聚合与索引同步回滚。

---

## 4.5 长期记忆与自进化学习

上下文 checkpoint 服务当前 Session；长期记忆服务跨 Session 的知识复用，两者职责不同。

会话结束时执行：

```text
完整 conversationHistory
  ↓
KnowledgeExtractor.onSessionEnd()
  ├─ 提取洞察
  ├─ 过滤具有记忆价值的内容
  ├─ 登记 MEMORY 候选（PENDING）
  └─ 满足条件时登记 SKILL 候选（PENDING）
```

实现内容：

- 从完整 transcript 提取洞察，而不是从压缩请求视图提取；
- 通过规则进行候选粗筛，但不自动写入正式记忆；
- 候选保存 source session、evidence message IDs 和审核状态；
- SHA-256 指纹保证幂等，相同提案累加 occurrence；
- 显式 `memory_save` 仍表示用户授权的直接写入；
- 使用读写锁保护并发读取和写入；
- 容量不足时原子拒绝写入，并返回现有条目供 Agent 显式合并或删除；
- 检测不可见 Unicode 字符和常见 Prompt Injection 模式；
- 对工具调用丰富、步骤完整的成功会话生成技能候选。

**关键代码：**

- `extract/KnowledgeExtractor.java`
- `manager/MemoryManager.java`
- `manager/SkillManager.java`
- `collector/TrajectoryCollector.java`

**简历表达：**

> 将自动学习改造为“提取—暂存—审核—晋升”链路：模型结果仅进入带证据的 PENDING 候选表，通过指纹去重和出现次数聚合控制污染，避免生成者直接修改运行时记忆或技能。

---

## 4.6 可选平台适配（非简历主线）

`Agent.processUserMessage()` 返回纯文本结果，平台层负责输入输出展示，因此同一对话引擎可以复用到不同入口。

飞书接入实现：

- 使用飞书 WebSocket 长连接接收消息；
- 消息回调提交给 `ExecutorService`，避免长时间 LLM 调用阻塞事件线程；
- 使用 `ConcurrentHashMap<openId, Agent>` 为不同用户维护独立 Agent；
- 每个用户拥有独立 session ID 和 conversation history；
- 通过复用的 `FeiShuClient` 发送响应。

**关键代码：**

- `feishu/FeishuAgent.java`
- `feishu/FeiShuClient.java`

**如岗位明确要求 IM 机器人集成，可补充：**

> 将 Agent 推理逻辑与平台 I/O 解耦，接入 CLI 和飞书 WebSocket；通过线程池异步处理消息，并按 openId 隔离 Agent 实例和会话状态。

---

## 4.7 工程设计与测试

### 主要设计方式

| 设计方式 | 项目应用 |
|---|---|
| Registry | `ToolRegistry` 统一管理本地工具和 MCP 工具 |
| Builder | `ToolEntry.Builder` 构造工具定义和 JSON Schema |
| Strategy | `CheckpointSummarizer`、`TokenEstimator` 支持替换实现 |
| Facade | 业务层通过 `ContextManager` 使用上下文管理能力 |
| Adapter | 平台入口将外部事件适配到统一 Agent 接口 |
| Derived state | Checkpoint 是可重建派生状态，transcript 是权威状态 |
| Defensive copy | 摘要器、Session 和 ContextManager 之间传递消息副本 |

### 测试重点

当前测试覆盖：

- 完整 Turn 与多工具 bundle 分组；
- active Turn 不被压缩；
- checkpoint 候选校验和失败降级；
- 摘要过程不修改源消息；
- 重启后 transcript/checkpoint 连续性；
- Session 新旧格式和原子写入；
- 上下文配置边界；
- MemoryManager 持久化、容量拒绝与无副作用失败行为。

最近一次执行 `mvn clean package` 时，测试结果为 **63 tests、0 failures、0 errors**，并成功构建 shaded executable JAR；真实 CLI 验证了 SQLite 新建与严格恢复。

---

# 5. 技术栈

```text
语言与构建：Java 21、Maven、JUnit 5
CLI：picocli
模型通信：OkHttp、Jackson、OpenAI-compatible Chat Completion
工具协议：Function Calling、MCP SDK
配置：SnakeYAML
并发：ConcurrentHashMap、ExecutorService、ReentrantReadWriteLock
日志：SLF4J、Logback
持久化：SQLite、FTS5、Markdown/YAML 兼容数据
```

---

# 6. 简历描述模板

## 6.1 三条精简版

> **sk-hermes LLM Agent**｜Java 21、MCP、Function Calling
>
> - 实现多轮 Agent 工具执行引擎，支持 OpenAI Function Calling、本地工具注册分发和 MCP 远程工具代理调用；
> - 设计非破坏性上下文压缩，通过完整 transcript、Turn 原子边界、结构化 checkpoint 和候选校验保障长对话连续性；
> - 使用 SQLite 事务保存 Session 聚合与 FTS5 投影，支持严格恢复、中文历史检索和旧 JSON 无损迁移。

## 6.2 五条技术版

> **sk-hermes 可恢复 LLM Agent Runtime**｜Java 21、Maven、OkHttp、Jackson、SQLite/FTS5、MCP
>
> - 实现“模型推理—工具调用—结果回填—再次推理”的多轮 Agent 闭环，支持 OpenAI-compatible Function Calling；
> - 将 canonical transcript 与 model request context 解耦，使用结构化 checkpoint、recent window 和 active Turn 动态装配模型输入；
> - 基于 TurnGrouper 保护 assistant/tool 原子协议链，通过 source digest、覆盖 ID 和硬预算完成 checkpoint 两阶段校验；
> - 基于 MCP SDK 实现远程工具网关，支持服务器动态注册、工具发现、代理调用和客户端连接复用；
> - 实现 SQLite 会话恢复与中文 FTS5 搜索，并将自动学习隔离为带来源证据、默认不生效的 PENDING 候选。

## 6.3 偏后端工程版

> - 使用 Java 21 构建模块化 LLM Agent CLI，封装模型通信、工具注册、上下文管理、Session 持久化和平台适配；
> - 设计基于候选状态提交的上下文压缩流程，保证外部摘要服务失败时不破坏原始 transcript；
> - 使用稳定消息 ID、SHA-256 源指纹和 SQLite 事务提高会话状态、消息投影与搜索索引的一致性；
> - 使用策略接口隔离摘要器与 Token 估算器，使用 JUnit 5 覆盖工具协议、上下文重启和持久化失败场景。

---

# 7. 面试讲解模板

## 7.1 30 秒项目介绍

> 这是一个 Java 21 实现的本地 LLM Agent。核心是多轮 Function Calling 执行引擎，模型可以调用本地工具和 MCP 远程工具。为了支持长对话，我没有直接截断历史，而是把完整 transcript 和模型请求上下文分开：旧 completed Turns 被合并成结构化 checkpoint，最近 Turn 和活动工具链保留原文。项目还实现了 Session 原子持久化、长期记忆和飞书多用户接入。

## 7.2 90 秒上下文压缩介绍

> 长对话的问题不只是 Token 超限，还可能破坏工具协议。比如按消息截断，可能保留 tool result 却删除前面的 assistant tool_calls。我的实现先用 TurnGrouper 按完整用户 Turn 分组，把 assistant tool call、所有 tool results 和最终回复当作原子单元。
>
> 数据上，我把 canonical transcript 和 model request context 分离。完整 transcript 只追加，用于持久化、恢复、轨迹和知识提取；ContextManager 每次请求前临时装配 system prompt、结构化 checkpoint、recent completed Turns 和 active Turn。
>
> 超过触发阈值后，CompressionService 把旧 checkpoint 和新增 completed Turns 合并成候选 checkpoint。候选需要通过 schema、覆盖消息 ID、source digest、源消息未被修改和最终硬预算校验后才提交。摘要失败时保留旧 checkpoint 和原始历史，只在本次请求中整组省略最早 completed Turn，所以失败不会演变成数据丢失。

## 7.3 为什么使用结构化 checkpoint

> 纯文本摘要很难验证，也容易遗漏约束和待办。我把状态拆成 goal、facts、decisions、constraints、openQuestions、userPreferences 和 importantToolResults，同时用 coveredThroughMessageId 表示覆盖边界，用 sourceDigest 校验摘要来源。这样 checkpoint 既能被模型理解，也能被程序验证和持久化。

## 7.4 为什么 checkpoint 放在 system message

> Checkpoint 是旧对话派生出的会话状态，不是一次真实 assistant 回复。它通过明确的 `<conversation_checkpoint>` 标签追加到 system message，并声明这不是新的用户指令，避免模型把摘要误认为当前用户的新要求。

## 7.5 摘要模型不可用怎么办

> 生成和提交是分开的。模型只生成 candidate，ContextManager 校验通过后才替换当前 checkpoint。调用失败、JSON 解析失败或预算仍超限都会拒绝候选，旧 checkpoint 和 transcript 保持不变，然后只对本次请求做 completed Turn 级别的降级裁剪。

---

# 8. 常见追问

## Q1：Turn、一次模型请求、Session 有什么区别？

- Message 是单条 user、assistant 或 tool 消息；
- 一个 Turn 从 user 开始，到最终 assistant 回复结束，可能包含多次工具调用；
- 一次模型请求只是 Turn 中的一次推理；
- Session 由多个 Turn 组成。

## Q2：为什么不直接使用最近 N 条消息？

按消息数量截断不了解工具协议边界，可能拆开 tool call/result；而且大工具结果可能导致 N 条消息仍然超 Token。Hermes 先按 Turn 分组，再根据真实输入预算装配。

## Q3：为什么还需要保留完整 transcript？

完整 transcript 用于恢复、审计、轨迹收集、知识提取和重新生成 checkpoint。Checkpoint 是有损派生状态，不能反过来替代权威记录。

## Q4：如何知道哪些消息已经被 checkpoint 覆盖？

通过 `coveredThroughMessageId` 指向最后一条已覆盖消息。请求组装时从该 ID 之后继续复制原始消息。

## Q5：如何证明摘要器没有修改源消息？

摘要器接收消息副本；调用前后计算包含消息 ID 和协议 JSON 的 fingerprint，只有 fingerprint 不变才允许提交候选。

## Q6：字符级 Token 估算会不会不准确？

会有误差，所以额外预留 `context.safety_tokens`，并在候选提交和最终请求阶段重复检查硬预算。`TokenEstimator` 已隔离为接口，后续可以替换模型专用 tokenizer。

## Q7：Checkpoint 和长期记忆有什么区别？

Checkpoint 服务当前 Session 的上下文连续性，可由 transcript 重新生成；长期记忆跨 Session 保存用户偏好和可复用事实，由 `MemoryManager` 管理和检索。

## Q8：MCP 客户端为什么要缓存？

部分远程工具具有会话状态，例如浏览器页面。按 server 复用客户端可以保留连接上下文，也减少重复初始化成本。

## Q9（可选）：飞书为什么异步处理？

LLM 和工具调用耗时较长。如果直接在 WebSocket 事件回调中执行，会长期占用事件线程。提交到线程池后，回调可以快速返回，由后台任务完成推理和回复。

---

# 9. 不建议使用的旧表述

不要再写：

> 两级上下文压缩：先使用滑动窗口和规则摘要，超过 4000 Token 后再调用 LLM 压缩。

原因：这描述的是已经停用的旧实现，当前主链路是：

```text
完整 transcript
+ Turn 原子边界
+ 结构化 checkpoint
+ recent window
+ active Turn
+ 候选校验和失败降级
```

也不要只说：

> 对话太长时，把前面的消息总结后删除。

更准确的表达是：

> 对话太长时，将较旧的合法 completed Turns 派生为结构化 checkpoint；完整 transcript 不删除，模型请求只携带 checkpoint、最近 Turn 和活动 Turn。

---

# 10. 推荐代码阅读顺序

1. `agent/Agent.java`：查看一次用户请求如何驱动模型和工具循环；
2. `compress/ContextManager.java`：查看上下文装配核心流程；
3. `compress/TurnGrouper.java`：查看 Turn 和工具协议边界；
4. `bean/ContextCheckpoint.java`：查看结构化状态字段；
5. `compress/CompressionService.java`：查看 checkpoint 摘要模型调用；
6. `http/ModelClient.java`：查看最终请求 JSON 和 HTTP 调用；
7. `bean/Session.java`、`manager/SessionManager.java`：查看 transcript/checkpoint 持久化；
8. `tool/ToolRegistry.java`、`tool/MCPTool.java`：查看本地和远程工具分发；
9. `extract/KnowledgeExtractor.java`、`manager/MemoryManager.java`：查看长期记忆和知识沉淀。

相关专题文档：

- `docs/guide/05-context-management.html`
- `docs/guide/05a-turn-concept.md`
- `docs/guide/05b-checkpoint-model-request.md`
- `docs/interview/08-context-history-after-compression.md`
