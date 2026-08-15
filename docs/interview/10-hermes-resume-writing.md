# 10 - sk-hermes 简历写作稿

> 适用方向：Java 后端、Java AI 应用、LLM Agent 工程  
> 更新日期：2026-08-14  
> 原则：只写当前代码已经实现、自己能够解释、能够定位到源码的能力。

## 一、项目在简历中的定位

sk-hermes 最适合被描述为：

> **一个不依赖 Spring AI、使用 Java 从底层实现的可恢复 LLM Agent Runtime。**

项目最有区分度的地方不是“调用了大模型”，而是自己实现了：

- OpenAI-compatible 模型通信与响应解析；
- 多轮 tool calling 执行闭环；
- 非破坏性上下文管理；
- SQLite 会话恢复、FTS5 中文历史搜索；
- Checkpoint v2 摘要质量门禁；
- 会话结束后的受控 Memory/Skill 候选提取；
- MCP 远程工具接入；
- 可执行 CLI。

简历中不要把所有类和细节全部写出来。建议保留 4～6 条最能体现设计能力的内容。

---

## 二、推荐项目标题

```text
sk-hermes 可恢复 LLM Agent Runtime｜个人项目
```

如果需要填写时间：

```text
sk-hermes 可恢复 LLM Agent Runtime｜个人项目｜2026.XX—至今
```

时间应根据实际开发记录填写，不要为了显得项目周期长而修改。

---

## 三、推荐技术栈

### 标准写法

```text
Java 21、Maven、SQLite/FTS5、OkHttp、Jackson、picocli、MCP SDK、SnakeYAML、JUnit 5、SLF4J
```

### 空间有限时

```text
Java 21、Maven、SQLite、OkHttp、Jackson、picocli、MCP SDK
```

不要把以下技术写入 sk-hermes 技术栈：

- Spring Boot；
- Spring AI；
- Spring AI Alibaba；
- RAG；
- Multi-Agent。

这些属于另一个智能 OnCall 项目，不是 sk-hermes 当前实现的核心技术栈。

---

## 四、推荐项目简介

### 版本 A：标准版

> sk-hermes 是一个基于 Java 21 从底层实现的可恢复 LLM Agent Runtime，支持 OpenAI-compatible 模型通信、多轮工具调用、MCP、SQLite 会话恢复与中文历史搜索，以及非破坏性上下文压缩。系统通过 Turn 原子边界、Checkpoint v2 质量门禁和待审核学习候选保证失败安全与知识治理。

### 版本 B：偏 Java 后端

> 基于 Java 21 实现模块化 LLM Agent Runtime，使用 OkHttp/Jackson 完成模型协议通信，以 SQLite 事务管理 Session 聚合、消息投影和 FTS5 索引，并围绕工具协议、上下文预算、故障回滚和 MCP 长连接进行工程化设计。

### 版本 C：偏 Agent 工程

> 从零实现的 LLM Agent Runtime，支持 Function Calling 多轮闭环、Checkpoint v2 上下文压缩、SQLite 会话搜索、MCP 工具扩展和受控学习候选，用于研究 Agent 的协议一致性、上下文和持续学习安全。

推荐优先使用版本 A。

---

## 五、可直接放入简历的五条版本

```text
项目名称：sk-hermes 可恢复 LLM Agent Runtime
技术栈：Java 21、Maven、SQLite/FTS5、OkHttp、Jackson、picocli、MCP SDK、JUnit 5

项目简介：基于 Java 从底层实现的 LLM Agent Runtime，支持多轮工具调用、MCP、SQLite 会话恢复与检索、非破坏性上下文管理和受控学习候选。

1. 基于 OkHttp + Jackson 实现 OpenAI-compatible 模型通信和 function calling 协议解析，构建“模型请求—工具分发—结果回填—再次推理”的多轮 Agent 执行闭环；通过 ToolRegistry 按名称注册和分发工具，使新增工具只需提供 JSON Schema 与 handler，无需修改 Agent 引擎。

2. 设计非破坏性上下文管理，将完整 canonical transcript 与单次模型请求视图分离；按照完整 Turn 保护 assistant tool_calls/tool result 协议边界，将较旧 completed Turns 增量合并为结构化 ContextCheckpoint，并通过覆盖 ID、sourceDigest、源消息不变性和硬预算完成候选校验，失败时保留旧 checkpoint 与原始历史。

3. 使用 SQLite 事务同时提交 Session 聚合、逐条消息投影与 FTS5 索引，支持严格 NEW/RESUME、旧 JSON 幂等无损迁移、中文 trigram 搜索及短查询 LIKE 回退；通过 commit 前故障注入验证恢复状态和索引同步回滚。

4. 构建本地与远程 Skill 管理能力，支持 Skill 搜索、安装、加载和同步；对远程 Skill ID 和 ZIP 解压路径进行规范化与目录边界检查，防止路径穿越，并由 Agent 将 Skill 内容注入模型上下文指导工具使用。

5. 将自动学习重构为受控候选链路，MEMORY/SKILL 提案仅以 PENDING 状态写入 SQLite，保存来源 Session 与证据消息，通过 SHA-256 指纹幂等聚合，禁止模型生成内容直接改变正式记忆或 Skill。
```

这套版本适合 Agent 工程或 Java AI 应用岗位。

---

## 六、四条精简版

如果简历空间有限，推荐使用下面四条：

```text
1. 基于 Java 21、OkHttp 和 Jackson 从底层实现 OpenAI-compatible 模型通信与 function calling 多轮闭环；ToolRegistry 通过 JSON Schema + handler 解耦工具声明、注册和执行。

2. 设计非破坏性上下文管理，分离完整 transcript 与模型请求视图，按照完整 Turn 保护工具调用协议，并使用经过覆盖范围、源摘要和预算校验的结构化 checkpoint 压缩较旧对话。

3. 使用 SQLite 事务同步持久化 Session 聚合、消息投影和 FTS5 索引，支持严格恢复、旧 JSON 无损迁移、中文全文搜索和故障回滚。

4. 将自动学习结果隔离为带来源证据的 PENDING 候选，通过指纹去重和 occurrence 聚合避免低质量记忆或 Skill 直接生效。
```

---

## 七、三条极简版

如果一页简历只能留三条：

```text
1. 使用 Java 21、OkHttp 和 Jackson 从底层实现 LLM Agent Runtime，支持 OpenAI-compatible function calling、多轮工具执行和可扩展 ToolRegistry。

2. 设计非破坏性上下文管理，将完整 transcript 与临时模型请求分离，通过 Turn 原子边界、结构化 checkpoint、Token 预算和失败降级避免压缩导致历史或工具协议丢失。

3. 实现 SQLite 会话恢复与中文历史搜索、Checkpoint v2 摘要质量门禁，以及默认不生效的 Memory/Skill 学习候选。
```

三条版信息密度最高，但面试官更容易针对每一句深入追问。

---

## 八、偏 Java 后端岗位版本

如果投递的是 Java 后端，而不是专门的 Agent 岗位，可以弱化 LLM 名词，强调架构、协议、状态与持久化。

```text
项目名称：sk-hermes 模块化智能 Agent 框架
技术栈：Java 21、Maven、SQLite/FTS5、OkHttp、Jackson、picocli、MCP SDK、JUnit 5

1. 使用 OkHttp 和 Jackson 封装 OpenAI-compatible HTTP 协议，完成消息序列化、响应解析、异常处理和 function calling 多轮状态流转。

2. 基于注册表模式设计 ToolRegistry，将工具元数据、JSON Schema 与 handler 封装为 ToolEntry，实现 Agent 引擎与具体工具解耦。

3. 将完整 transcript、Checkpoint v2 和临时请求上下文分层管理；使用 SQLite 事务同步保存 Session 聚合、消息投影与 FTS5 索引。

4. 实现受控学习候选、MCP Client 按 server 缓存复用和远程 Skill 路径安全检查；自动提取结果默认不改变运行时知识。
```

后端岗位面试时应重点准备：

- 状态如何管理；
- 为什么需要防御性复制；
- Session 如何安全写入；
- 连接什么时候创建、复用和关闭；
- 工具注册如何满足开闭原则；
- 异常如何降级。

---

## 九、偏 Agent 工程岗位版本

```text
项目名称：sk-hermes 可恢复 LLM Agent Runtime
技术栈：Java 21、SQLite/FTS5、OkHttp、Jackson、MCP SDK、picocli

1. 从零实现模型协议层与 ReAct 风格工具执行循环，解析 assistant tool_calls，按照 tool_call_id 回填工具结果并持续推理，直到生成最终回答或达到最大工具轮次。

2. 实现 Turn-aware 上下文管理，将 assistant tool call、对应 tool results 和最终 assistant 回复作为原子 bundle；较旧 completed Turns 增量生成结构化 ContextCheckpoint，并与 recent/active Turns 共同组装模型请求。

3. 建立带来源证据的学习候选链路，Memory/Skill 提案默认 PENDING，通过指纹幂等聚合，禁止未经审核的模型输出直接改变运行时知识。

4. 使用 SQLite 事务提交 Session 聚合、消息投影和 FTS5 索引，支持严格恢复、旧 JSON 无损迁移与中文历史搜索；通过 MCP 网关扩展远程工具能力。
```

注意：如果简历写了“ReAct 风格”，面试时必须能够说明：

```text
Thought/Planning 由模型内部完成
→ Action 对应 tool_calls
→ Observation 对应 tool result
→ 再次调用模型
```

不要声称项目完整复刻了某个 ReAct 框架，除非代码确实实现了对应状态模型。

---

## 十、每条简历描述对应的源码

| 简历能力 | 关键代码 |
|---|---|
| 模型 HTTP 通信 | `http/ModelClient.java` |
| Agent 工具闭环 | `agent/Agent.java` |
| 工具注册与分发 | `tool/ToolRegistry.java`、`bean/ToolEntry.java` |
| 上下文预算和组装 | `compress/ContextManager.java` |
| Turn 原子边界 | `compress/TurnGrouper.java`、`compress/ConversationTurn.java` |
| 结构化 checkpoint | `bean/ContextCheckpoint.java`、`compress/CompressionService.java` |
| Session 持久化 | `bean/Session.java`、`manager/SessionManager.java` |
| SQLite 与全文搜索 | `manager/SqliteSessionStore.java`、`tool/SessionTool.java` |
| 摘要质量门禁 | `compress/CheckpointQualityValidator.java`、`compress/CriticalArtifactExtractor.java` |
| 长期记忆 | `manager/MemoryManager.java` |
| 会话后提取 | `extract/KnowledgeExtractor.java` |
| 学习候选 | `manager/LearningCandidateManager.java`、`bean/LearningCandidate.java` |
| Skill 管理 | `manager/SkillManager.java`、`tool/SkillTool.java` |
| 远程 Skill | `http/SkillHubClient.java`、`tool/RemoteSkillTool.java` |
| ZIP 路径安全 | `utils/ZipUtils.java` |
| MCP 工具网关 | `tool/MCPTool.java` |

简历中的每一条都应该能够在两分钟内定位到这些代码，并说明核心方法。

---

## 十一、30 秒项目介绍

> sk-hermes 是我使用 Java 21 从底层实现的可恢复 LLM Agent Runtime。项目通过 OkHttp 和 Jackson 完成模型请求、响应解析和 Function Calling 多轮闭环；使用 SQLite 保存可恢复 Session 并提供中文历史搜索，以 Checkpoint v2 质量门禁控制长对话摘要，并把自动学习隔离为待审核候选。

---

## 十二、90 秒项目介绍

> sk-hermes 是一个基于 Java 21 实现的可恢复 LLM Agent Runtime。我没有使用 Spring AI，而是使用 OkHttp 和 Jackson 自己完成 OpenAI-compatible 模型通信和 Function Calling 协议解析。
>
> Agent 的主链路是用户消息进入完整 transcript，调用模型后解析 assistant tool_calls，由 ToolRegistry 按名称分发工具，再将 tool result 按 tool_call_id 回填，持续调用模型直到获得最终文本。工具通过 JSON Schema 和 handler 注册，因此新增工具不需要修改 Agent 引擎。
>
> 为了解决长对话问题，我把完整 transcript 与模型请求视图分离。ContextManager 按完整 Turn 保护工具链；Checkpoint v2 把 LLM 语义摘要和路径、URL、版本号的确定性提取结合起来，只有覆盖边界、source digest、证据召回和预算全部通过才提交。
>
> 完整 Session 以 SQLite 聚合快照保存，同时建立逐条消息和 FTS5 投影，支持严格恢复、旧 JSON 无损迁移和 `session_search`。会话结束后的 Memory/Skill 提取结果只进入带证据的 PENDING 候选表，不会自动改变 Agent。项目还支持远程 Skill 和 MCP 工具服务器。

---

## 十三、面试中优先展开的三个亮点

不要把六个模块平均讲一遍。推荐按下面顺序展开。

### 第一优先：Agent 工具闭环

因为这是整个项目的核心，面试官容易理解，也能证明项目不是简单聊天 Demo。

重点说明：

```text
assistant(tool_calls)
→ 先把 assistant 消息写入 transcript
→ 根据 function.name 在 ToolRegistry 中找到 handler
→ 解析 arguments JSON
→ 执行工具
→ 写入匹配 tool_call_id 的 tool result
→ 再次调用模型
```

### 第二优先：非破坏性上下文管理

重点说明：

- transcript 是权威数据；
- model request 是临时派生视图；
- Turn 不能拆分工具调用链；
- checkpoint 是结构化候选；
- 候选必须经过覆盖范围、源摘要和预算校验；
- 失败不能清空原始历史。

### 第三优先：MCP 或自进化二选一

如果岗位偏工程和平台，讲 MCP：

- 动态 Server；
- 长连接复用；
- 有状态工具连续性；
- 失败后移除失效 Client。

如果岗位偏 Agent 和模型应用，讲自进化：

- 会话结束触发；
- LLM 提取候选；
- 程序过滤；
- Memory 与 Skill 分流；
- 容量拒绝、显式记忆整理和安全持久化。

---

## 十四、不建议写入简历的内容

### 1. 不要再写旧版两级上下文压缩

不要写：

```text
Level 1 消息打分和规则摘要，零 Token 成本；
Level 2 LLM 语义压缩；
压缩后清空历史消息。
```

这已经不是当前主链路，而且会暴露历史丢失和工具协议截断问题。

### 2. 不要写无法证明的收益

没有测试数据时，不要写：

```text
Token 成本降低 80%
响应速度提升 50%
记忆准确率达到 95%
```

可以写：

```text
控制长对话输入规模
避免压缩覆盖完整历史
降低低质量记忆入库
```

这些属于实现目标，不是假造指标。

### 3. 不要把“调用 API”写成“设计框架”

例如只调用 SDK 创建 MCP Client，不应夸大为“设计 MCP 协议”；正确写法是：

> 基于 MCP SDK 实现远程工具网关和 Client 生命周期管理。

### 4. 不要把自进化描述成模型自动修改代码

当前自进化主要是：

- 提取洞察；
- 沉淀长期记忆；
- 生成 Skill 候选；
- 由 Agent 持久化和复用。

不要写成：

> Agent 能够完全自主修改自身代码并自动升级。

### 5. 不要混入第二个项目能力

sk-hermes 当前不应写：

- Multi-Agent Supervisor；
- Agentic RAG；
- rerank；
- SSE；
- Spring AI Alibaba。

---

## 十五、如果需要量化，应该怎么做

简历量化必须来自实际测量。可以后续补充：

- 上下文压缩前后的估算 token 数；
- checkpoint 覆盖的 completed Turn 数；
- 工具调用链最大轮次；
- MCP Client 重用次数；
- Session 恢复测试数量；
- 记忆最大容量、超限拒绝和显式整理情况；
- 自动化测试数量。

可以使用以下占位模板，但在获得真实数据前不要直接写入简历：

```text
通过结构化 checkpoint 将典型长会话模型输入从 [X] tokens 降至 [Y] tokens，
同时保持完整 transcript 和活动工具链不变。
```

```text
针对上下文、Session 恢复、工具协议和记忆容量整理编写 [X] 个自动化测试，
覆盖摘要失败、非法 tool result、旧格式迁移和写入失败等异常场景。
```

---

## 十六、投递前检查清单

- [ ] 技术栈中没有 Spring AI、RAG 和 Multi-Agent；
- [ ] 没有旧版 Level 1/Level 2 上下文压缩；
- [ ] 没有声称压缩会清空历史；
- [ ] 能解释 `Agent.processUserMessage()` 完整调用链；
- [ ] 能解释 `ContextCheckpoint` 如何生成和发送；
- [ ] 能解释 Turn、Message、Tool Round 和 Session 的区别；
- [ ] 能解释长期记忆和 checkpoint 的区别；
- [ ] 能解释 Skill、Tool 和 Agent 的职责边界；
- [ ] 能解释 MCP Client 为什么需要复用；
- [ ] 所有量化数据都有实际测试依据；
- [ ] 每条描述都能定位到具体类和核心方法。

---

## 十七、最终推荐稿

如果只保留一份，建议直接使用下面这版：

```text
sk-hermes 可恢复 LLM Agent Runtime｜个人项目
技术栈：Java 21、Maven、SQLite/FTS5、OkHttp、Jackson、picocli、MCP SDK、JUnit 5

项目简介：基于 Java 从底层实现的 LLM Agent Runtime，支持 OpenAI-compatible 多轮工具调用、MCP、SQLite 会话恢复与检索、非破坏性上下文管理和受控学习候选。

- 基于 OkHttp + Jackson 实现模型通信和 function calling 协议解析，构建“模型请求—工具分发—结果回填—再次推理”的多轮 Agent 闭环；ToolRegistry 通过 JSON Schema + handler 解耦工具注册和执行。

- 设计非破坏性上下文管理，将完整 transcript 与单次模型请求视图分离；按照完整 Turn 保护 assistant tool_calls/tool result 协议边界，将旧对话增量合并为结构化 ContextCheckpoint，并通过覆盖 ID、sourceDigest 与硬预算校验后提交，摘要失败时不修改原始历史。

- 使用 SQLite 事务同步提交 Session 聚合、消息投影和 FTS5 索引，支持严格 NEW/RESUME、旧 JSON 幂等迁移和中文 trigram 搜索；通过故障注入验证索引与恢复状态同步回滚。

- 基于 MCP SDK 实现远程工具网关，支持动态注册 MCP Server，并按 server 名缓存复用 McpSyncClient，保证 Playwright 等有状态服务在多次工具调用间保持上下文连续。

- 将自动学习重构为 PENDING 候选链路，记录来源 Session 与证据消息并通过 SHA-256 指纹幂等聚合，禁止模型生成内容直接修改正式 Memory 或 Skill。

- 实现受控同步子 Agent 委托，父 Agent 通过 delegate_task 调用预定义 profile；子 Agent 使用独立临时上下文和工具白名单，并通过超时、深度、每 Turn 数量及结果大小限制控制执行边界，当前不宣称并行 Multi-Agent 编排。
```
