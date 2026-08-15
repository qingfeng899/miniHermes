# 11 - 项目最难的地方：长对话上下文管理

## 面试问题

> 你这个项目最难的地方是什么？

推荐优先回答：

> **最难的是长对话上下文管理，尤其是在压缩模型输入的同时，保证完整历史、工具调用协议和会话恢复的一致性。**

这个问题比“如何调用大模型 API”更能体现系统设计、数据一致性、异常降级和测试能力。

---

## 一、30 秒回答

> 项目中最难的是长对话上下文压缩。难点不只是减少 Token，而是压缩时不能破坏完整历史，也不能拆开 assistant 的 tool call 和对应的 tool result。
>
> 我把完整 transcript 和单次模型请求上下文分开：完整 transcript 只追加、不修改；发送模型前，再由 ContextManager 按完整 Turn 分组，把较旧的已完成 Turn 转换成结构化 checkpoint，同时逐字保留最近 Turn 和当前活动工具链。
>
> Checkpoint 不会直接生效，而是先校验覆盖消息 ID、源消息摘要、精确证据召回和最终 Token 预算。路径、URL、版本号由确定性通道提取；失败时保留旧 checkpoint 和完整历史，只对当前请求做安全降级。

---

## 二、90 秒回答

> 我认为项目最难的部分是长对话上下文管理，因为它本质上是一个状态一致性问题，而不只是把旧消息总结一下。
>
> 早期实现中，`conversationHistory` 同时承担了完整历史、模型请求消息和压缩结果三个职责。压缩时如果直接清空历史并写入摘要，就可能造成原始消息丢失。更麻烦的是，Agent 使用 Function Calling，一次用户请求中可能包含 assistant tool call、多个 tool result 和最终 assistant 回复。如果按单条消息或 Token 从中间截断，就会破坏工具协议。
>
> 后来我把数据分成两层：第一层是 canonical transcript，保存完整的 user、assistant 和 tool 消息，只追加、不被压缩覆盖；第二层是 model request context，每次请求模型前临时组装。
>
> 组装时先用 `TurnGrouper` 按完整用户 Turn 分组，把 assistant tool call、匹配的 tool results 和最终回复看作一个原子单元。对于较旧的 completed Turns，再由 LLM 生成结构化 `ContextCheckpoint`，保存目标、事实、决策、约束、用户偏好和未解决问题。
>
> Checkpoint 采用候选提交机制：模型只负责生成 candidate，程序还要校验 schema version、覆盖消息 ID、source digest、源消息没有被修改，以及组装后的请求没有超过硬预算。全部通过后才替换旧 checkpoint。
>
> 如果摘要模型超时或者返回非法结果，系统不会清空历史，而是保留原 checkpoint，只在当前模型请求中整组省略最早的 completed Turn。完整 transcript 仍然可以用于 Session 恢复、轨迹收集和知识提取。

---

## 三、为什么这个问题难

这个问题同时存在多个互相制约的目标：

```text
既要减少模型输入 Token
        +
不能删除完整历史
        +
不能拆开工具调用链
        +
摘要模型本身可能失败
        +
程序重启后还要恢复压缩位置
```

面试时可以概括成：

> 最难的是同时满足 Token 预算、协议完整性、数据可恢复性和外部模型失败安全这几个互相制约的目标。

---

## 四、问题—方案—结果结构

### 1. 问题

模型上下文窗口有限，长对话必须控制输入规模，但原始对话又要用于：

- Session 恢复；
- 日志和审计；
- 工具协议验证；
- 轨迹收集；
- 知识提取；
- 重新生成 checkpoint。

### 2. 旧方案的问题

如果直接在 `conversationHistory` 上做滑动窗口，并在摘要后执行：

```java
conversationHistory.clear();
conversationHistory.addAll(compressedMessages);
```

可能导致：

- 原始 user、assistant、tool 消息无法恢复；
- 最近 assistant 回复或 tool result 丢失；
- 摘要器修改原消息 role/content；
- tool result 找不到对应的 assistant tool call；
- Session 文件只保存压缩后的残缺历史。

### 3. 核心设计

```text
Canonical Transcript
完整、只追加、不覆盖
        │
        ▼
TurnGrouper
识别 completed / active / invalid Turn
        │
        ▼
ContextManager
计算预算、选择可压缩 Turn
        │
        ├─ 旧 completed Turns → ContextCheckpoint
        ├─ recent Turns       → 保留原文
        └─ active Turn        → 完整保留
        │
        ▼
临时 Model Request
```

### 4. 安全保证

Checkpoint 必须经过以下校验才能提交：

1. schema version 正确；
2. `coveredThroughMessageId` 与本次压缩边界一致；
3. `sourceDigest` 与源消息指纹一致；
4. checkpoint 包含有效结构化状态；
5. `criticalArtifacts` 完整保留源消息中的路径、URL 和版本号；
6. 摘要前后源消息没有变化；
7. 使用候选重新组装后不超过硬输入预算。

### 5. 最终结果

- 压缩不会修改完整 transcript；
- assistant/tool bundle 不会被拆开；
- 摘要失败不会覆盖旧状态；
- SQLite Session 聚合分别保存 transcript 和 checkpoint；
- 原始消息同步建立 FTS5 投影，摘要遗漏时可用 `session_search` 回查；
- 重启后能够继续从 checkpoint 覆盖位置之后组装消息；
- 轨迹和知识提取仍然读取完整历史。

---

## 五、核心数据流

```text
Agent.processUserMessage()
        │
        ├─ 将 user/assistant/tool 追加到完整 transcript
        │
        ▼
ContextManager.assemble()
        │
        ├─ copyNonSystem()：复制消息，不修改源历史
        ├─ TurnGrouper.group()：识别 Turn 与工具 bundle
        ├─ TokenEstimator：计算输入预算
        ├─ CheckpointSummarizer：生成 checkpoint candidate
        ├─ 校验并提交 candidate
        └─ buildRequest()：组装临时模型请求
                │
                ▼
ContextAssemblyResult.messages()
                │
                ▼
ModelClient.chatCompletion()
```

---

## 六、常见追问

### 追问 1：为什么不用简单滑动窗口？

> 滑动窗口只知道消息顺序，不理解工具协议边界。如果从中间截断，可能保留 `role=tool` 消息，却删除前面的 assistant `tool_calls`，模型会认为协议非法。
>
> 所以我不是按单条消息裁剪，而是按完整 Turn 处理。整个工具 Turn 要么由 checkpoint 表示，要么完整保留。

### 追问 2：什么是 Turn？

> Turn 是从一条 user 消息开始，到最终 assistant 回复结束的一组完整协议消息。
>
> 没有工具时通常是 user 加 assistant；有工具时还包含 assistant tool calls、所有匹配的 tool results，以及最终 assistant 回复。一个 Turn 可能包含多次模型请求，但在压缩时必须作为原子单元。

### 追问 3：为什么使用结构化 checkpoint？

> 普通文本摘要很难验证，也容易遗漏用户约束和未解决问题。
>
> 所以我把摘要拆成 `goal`、`facts`、`decisions`、`constraints`、`completedActions`、`openQuestions`、`userPreferences` 和 `importantToolResults`。
>
> 另外增加 `coveredThroughMessageId` 和 `sourceDigest`，让程序知道摘要覆盖到了哪里，以及摘要对应的是哪一批源消息。

### 追问 4：Checkpoint 怎么发送给模型？

> Checkpoint 不是一个独立的 OpenAI API 字段。它通过 `toContextBlock()` 转成带 `<conversation_checkpoint>` 标签的文本，再追加到 system message。
>
> 最终模型收到的是 system prompt 加 checkpoint，再加 checkpoint 覆盖位置之后的 recent Turns 和 active Turn。

### 追问 5：LLM 生成错误摘要怎么办？

> LLM 只生成候选 checkpoint，不直接修改正式状态。
>
> 程序会校验 schema、覆盖 ID、source digest、非空内容和最终 Token 预算。任何一步失败都会拒绝候选，保留旧 checkpoint 和完整 transcript。

可以补充：

> 我把外部模型看成不可靠依赖，而不是可信数据库。

### 追问 6：摘要失败，但请求仍然太长怎么办？

> 系统会从当前临时请求中，按完整 Turn 省略最早的 completed Turn，但不会删除 canonical transcript。
>
> 如果最后 system prompt 和 active Turn 自身都超过硬预算，就抛出受控的 `ContextWindowExceededException`，而不是继续破坏数据。

### 追问 7：Token 预算怎么算？

```text
inputBudget
= contextWindow
- maxOutputTokens
- safetyTokens
- toolDefinitionsTokens
```

然后计算：

```text
triggerBudget = inputBudget × triggerRatio
targetBudget  = inputBudget × targetRatio
```

解释：

> 工具 definitions 也会占用模型输入，因此必须提前扣除；同时预留输出 Token 和安全余量，防止字符估算误差导致请求仍然超限。

### 追问 8：程序重启后怎么恢复？

> Session 分开保存完整 transcript 和 checkpoint。Checkpoint 的 `coveredThroughMessageId` 指向最后一条已覆盖消息，重启后从该消息之后继续装配原始历史。
>
> 如果覆盖 ID 无法在 transcript 中找到，系统采用保守策略重新包含原始消息，而不是盲目删除。

### 追问 9：如何证明摘要没有修改原消息？

> 摘要器只接收消息副本。程序还会在摘要前后计算包含消息 ID 和协议 JSON 的 fingerprint，只有源消息保持不变，候选 checkpoint 才可能提交。

---

## 七、核心代码定位

### `ContextManager`

核心方法：

```java
ContextAssemblyResult assemble(
    List<ModelMessage> canonicalTranscript,
    String systemPrompt,
    List<Map<String, Object>> toolDefinitions
)
```

职责：

- 复制 transcript；
- 计算输入预算；
- 选择可压缩 Turn；
- 生成并校验 checkpoint；
- 组装临时模型请求；
- 执行非破坏性降级。

### `TurnGrouper`

核心方法：

```java
List<ConversationTurn> group(List<ModelMessage> transcript)
```

职责：

- user 消息开始新 Turn；
- assistant tool calls 创建待完成调用集合；
- tool result 必须匹配 `tool_call_id`；
- 最终 assistant 回复结束 Turn；
- 检测孤立、重复和错误顺序的工具消息。

### `ContextCheckpoint`

核心字段：

```text
schemaVersion
coveredThroughMessageId
sourceDigest
estimatedTokens
createdAt
goal
facts
decisions
constraints
completedActions
openQuestions
userPreferences
importantToolResults
```

### `CompressionService`

职责：

- 把旧 checkpoint 和新 completed Turns 组合成摘要 prompt；
- 调用低 temperature 的提取模型；
- 解析严格 JSON；
- 生成尚未提交的 checkpoint candidate。

### `Session` / `SessionManager`

职责：

- 分别保存完整 transcript 和 checkpoint；
- 保存 message ID、tool calls 和 tool-call ID；
- 兼容旧 Session 格式；
- 使用 SQLite 事务原子更新 Session 聚合、消息投影和 FTS 索引。

对应文件：

- `src/main/java/com/skcto/hermes/compress/ContextManager.java`
- `src/main/java/com/skcto/hermes/compress/TurnGrouper.java`
- `src/main/java/com/skcto/hermes/bean/ContextCheckpoint.java`
- `src/main/java/com/skcto/hermes/compress/CompressionService.java`
- `src/main/java/com/skcto/hermes/bean/Session.java`
- `src/main/java/com/skcto/hermes/manager/SessionManager.java`
- `src/main/java/com/skcto/hermes/agent/Agent.java`

---

## 八、第二个难点

如果面试官继续问：

> 还有其他难点吗？

可以回答 Session 持久化：

> 第二个难点是 Session 持久化，因为不仅要保存 role 和 content，还要保存 message ID、tool calls、tool-call ID、timestamp 和 checkpoint；同时还要保证聚合、消息投影和搜索索引彼此一致。我的做法是严格区分 `NEW` 与 `RESUME` 语义，通过 SQLite 单事务更新三类数据，并保留旧 JSON Session 的幂等迁移；提交失败时整体回滚。

可以将两个难点串联起来：

```text
运行时：
ContextManager 保证模型请求安全

持久化：
SessionManager 保证重启恢复安全
```

---

## 九、不建议的回答方式

### 不要只列技术名词

不推荐：

> 最难的是 MCP、上下文压缩、有界记忆、Function Calling。

问题：没有解释为什么难，以及自己做了什么设计决策。

### 不要把困难描述成代码量

不推荐：

> 类比较多，调用链比较复杂。

问题：不能体现解决问题的能力。

### 不要使用无法证明的量化数据

不推荐：

> 压缩后 Token 降低了 80%。

除非确实做过压测，否则不要写具体比例。

### 不要讲旧版两级压缩

不推荐：

> 先使用规则摘要，超过 4000 Token 后再调用 LLM 进行二级压缩。

当前更准确的架构是：

```text
完整 transcript
+ Turn 原子边界
+ 结构化 checkpoint
+ 候选校验
+ 非破坏性降级
```

---

## 十、最终背诵版

> 我这个项目最难的部分是长对话上下文管理。难点不是简单减少 Token，而是在压缩时还要保证完整历史可恢复、工具调用协议不被拆分，并处理摘要模型失败。
>
> 我的方案是把 canonical transcript 和 model request context 分离。完整 transcript 只追加，用于持久化、轨迹和知识提取；每次请求模型前，ContextManager 再按完整 Turn 临时装配上下文。较旧的 completed Turns 会进入结构化 ContextCheckpoint，最近 Turn 和 active Turn 保留原文。
>
> Checkpoint 采用候选提交机制，只有 schema、覆盖消息 ID、source digest、源消息不变性和最终预算全部校验通过后才会替换旧状态。如果摘要失败，系统保留旧 checkpoint 和完整 transcript，只在当前请求中按完整 Turn 安全降级。
>
> 这个设计最终解决的不只是 Token 超限，也解决了工具协议完整性、会话恢复和外部模型失败时的数据一致性问题。

---

## 十一、练习建议

建议分别练习三个版本：

- **30 秒版本**：问题、核心方案、结果；
- **90 秒版本**：补充旧问题、Turn、checkpoint 和失败降级；
- **深入版本**：能够回答预算公式、候选校验、Session 恢复和工具协议边界。

回答时不要一开始就报类名。先说明问题和设计冲突，面试官追问实现时，再定位到 `ContextManager`、`TurnGrouper` 和 `ContextCheckpoint`。
