# 08 - 压缩后的历史消息如何处理

## 面试问题

> 你的 Agent 在上下文超过模型窗口后会压缩历史消息。压缩完成以后，原来的历史消息怎么处理？是直接删除吗？

## 30 秒回答

不会直接删除。我把完整对话作为 **canonical transcript（权威会话记录）** 追加保存，压缩只生成一份派生的结构化 `ContextCheckpoint`。后续请求发送的是：

```text
system prompt
+ checkpoint
+ 最近若干个完整 turn
+ 当前活动 turn
```

被 checkpoint 覆盖的旧消息不再逐条发送给模型，但仍然保存在 transcript 和 SQLite Session 聚合中，可以用于恢复、审计、`session_search`、重新生成摘要和候选提取。只有当前请求视图被缩短，原始数据没有被删除。

## 2 分钟完整回答

旧版本直接把 `conversationHistory` 清空，再写入摘要和最后一条用户消息。这种做法有三个问题：

1. 摘要失败或漏信息后，原消息无法恢复；
2. assistant tool call 和 tool result 可能被拆开，破坏模型协议；
3. Session 持久化会继续使用压缩结果覆盖磁盘文件，导致数据永久丢失。

现在我把数据分成三层：

```text
┌──────────────────────────────────────┐
│ Canonical Transcript                 │
│ 完整 user / assistant / tool 消息     │
│ 只追加，不因压缩而删除或覆盖            │
└────────────────┬─────────────────────┘
                 │ 派生
                 ▼
┌──────────────────────────────────────┐
│ ContextCheckpoint                    │
│ 目标、事实、决策、约束、待解决问题等      │
│ coveredThroughMessageId + sourceDigest│
└────────────────┬─────────────────────┘
                 │ 装配
                 ▼
┌──────────────────────────────────────┐
│ Model Request Context                │
│ system + checkpoint + recent + active│
└──────────────────────────────────────┘
```

因此，所谓“压缩历史消息”，准确地说不是压缩或修改原始 transcript，而是：

- 用 checkpoint 表示较早的已完成 turn；
- 从本次模型请求中省略这些旧 turn 的逐条原文；
- 继续逐字保留最近的已完成 turn；
- 完整保留正在执行的活动 turn；
- 将原始消息继续保存在内存和磁盘中。

这是一种 **原始数据与工作视图分离** 的设计。Transcript 是事实来源，checkpoint 是缓存，模型上下文是一次性请求视图。

## 实际处理流程

### 1. 新消息先进入权威 Transcript

`Agent.processUserMessage()` 收到用户输入后，先追加到 `conversationHistory`：

```java
conversationHistory.add(ModelMessage.user(input));
```

模型返回的 assistant 消息和工具结果也继续追加到同一个列表。该列表不会再被压缩逻辑执行 `clear()`。

### 2. 请求前临时装配上下文

调用模型前，通过 `ContextManager` 创建临时请求：

```java
ContextAssemblyResult context = contextManager.assemble(
        conversationHistory,
        buildSystemPrompt(),
        toolDefinitions);

modelClient.chatCompletion(context.messages(), toolDefinitions, false);
```

`context.messages()` 只服务于当前模型请求，不会覆盖 `conversationHistory`。

### 3. 只压缩已经完成的 Turn

一个完整 turn 包含：

```text
user
assistant(tool_calls)
tool(result)
assistant(final answer)
```

只有已经出现最终 assistant 回复的 turn 才能进入 checkpoint。正在执行工具调用的活动 turn 必须原样保留，避免 tool result 找不到对应的 tool call。

### 4. Checkpoint 记录覆盖位置

`ContextCheckpoint` 使用：

- `coveredThroughMessageId`：表示摘要已经覆盖到哪条消息；
- `sourceDigest`：验证候选确实来自预期源消息；
- `schemaVersion`：支持结构升级；
- `goal`、`facts`、`decisions`、`constraints` 等：保存结构化状态。

后续装配时，checkpoint 已经覆盖的消息不再逐条发送，只发送覆盖位置之后的消息。

### 5. SQLite 同时保存 Transcript 和 Checkpoint

落盘时保存的是：

```json
{
  "schema_version": 2,
  "transcript": [
    {"id": "...", "role": "user", "content": "..."},
    {"id": "...", "role": "assistant", "tool_calls": []},
    {"id": "...", "role": "tool", "tool_call_id": "..."}
  ],
  "checkpoint": {
    "coveredThroughMessageId": "...",
    "sourceDigest": "...",
    "goal": "..."
  }
}
```

实际数据以 `sessions.payload_json` 聚合快照保存，同时生成 `messages` 与 FTS5 查询投影。三者在同一个事务提交，所以即使重启进程，也能恢复完整 transcript 和 checkpoint，并继续搜索原始历史。

## 为什么不直接删除旧消息？

因为摘要是有损的。直接删除原消息会失去以下能力：

- 摘要质量不佳时重新生成；
- 定位模型在某次对话中的错误判断；
- 审计工具调用参数和返回结果；
- 从完整轨迹中提取知识和技能；
- 升级摘要 schema 后重新构建 checkpoint；
- 恢复摘要遗漏的文件路径、版本号、错误信息或约束。

因此我把删除策略和上下文压缩分开。当前版本优先保证正确性，Transcript 暂时持续增长；未来可以单独增加归档或保留期限，而不是在压缩过程中顺便删除数据。

# 可能的追问

## 追问 1：既然旧消息还保存着，为什么能减少 Token？

Token 成本取决于本次发送给模型的内容，而不是本地存了多少数据。旧消息保留在磁盘和内存中，但请求只发送 checkpoint、最近 turn 和活动 turn，所以仍然能降低输入 token。

## 追问 2：Checkpoint 摘要失败怎么办？

Checkpoint 采用两阶段处理：先生成候选，再校验。网络异常、空响应、非法 JSON、source digest 不匹配或预算校验失败时，候选不会提交，系统继续使用旧 checkpoint。

如果当前请求超过硬预算，系统只从这一次请求中省略最早的 completed turn，原始 transcript 不变。

## 追问 3：摘要遗漏了重要信息怎么办？

我使用了多层保护：

1. 最近若干 completed turn 逐字保留；
2. 活动 turn 永远不摘要；
3. Checkpoint v2 使用目标、事实、决策、约束、待解决问题等结构化字段；
4. 路径、URL、版本号由确定性提取器写入 `criticalArtifacts`，质量门禁会拒绝遗漏精确证据的候选；
5. 原始 transcript 始终存在，可以通过 `session_search` 回查或重新生成摘要。

但 LLM 摘要仍然存在语义遗漏风险，所以 checkpoint 不能替代原始记录，只能作为派生缓存。

## 追问 4：如何保证 Tool Call 不被截断？

通过 `TurnGrouper` 把 assistant tool call、所有匹配的 tool result 和最终 assistant 回复组成原子 turn。整个 turn 要么进入 checkpoint，要么逐字保留，不能只保留一半。

同时会校验：

- 是否存在孤立 tool result；
- `tool_call_id` 是否重复；
- 是否缺少对应结果；
- 工具结果是否按正确顺序出现。

## 追问 5：为什么把 Checkpoint 放在 System Context，而不是 Assistant 消息？

Checkpoint 表示派生状态，不是某一次 assistant 的真实回复。如果伪装成 assistant 消息，模型可能误以为这是历史回答。

当前做法是在 system prompt 中加入明确分隔的 `<conversation_checkpoint>` 块，并告诉模型这是派生状态，不是新的用户指令。

## 追问 6：压缩什么时候触发？

先计算输入预算：

```text
inputBudget = contextWindow
            - maxOutputTokens
            - safetyTokens
            - toolDefinitionsTokens
```

请求估算超过 `inputBudget × triggerRatio` 时尝试生成 checkpoint，目标是压到 `inputBudget × targetRatio` 附近。

## 追问 7：当前用户一次输入就超过窗口怎么办？

如果 system prompt 加活动 turn 本身已经超过硬预算，就不能通过摘要旧历史解决。这时返回受控的 `ContextWindowExceededException`，提示缩短请求或提高模型 context window，不删除任何数据。

## 追问 8：Transcript 会不会无限增长？

会，这是当前实现有意接受的权衡：先保证数据不丢失，再单独设计生命周期策略。

后续可以增加：

- 按会话结束时间归档；
- 对旧 Session 的 transcript 与 FTS 投影做归档或分区；
- 配置保留期限；
- 将冷数据导出到归档文件或对象存储；
- 在确认已持久化和可恢复后执行清理。

但这些属于存储生命周期管理，不应和模型上下文压缩混在一起。

## 追问 9：Checkpoint 会不会发生“摘要的摘要”导致漂移？

当前是增量合并：旧 checkpoint 加新进入压缩范围的 completed turns。它确实可能随着次数增加产生语义漂移。

缓解方式包括：

- 保留完整 transcript；
- 记录 `coveredThroughMessageId` 和 `sourceDigest`；
- 定期从原始 transcript 完整重建 checkpoint；
- 对关键字段增加确定性校验；
- 用测试验证决策和约束不会在重复压缩中消失。

当前版本已经具备重新构建所需的原始数据，但“定期完整重建”仍属于后续优化。

## 追问 10：为什么不用向量数据库直接检索旧消息？

两者解决的问题不同：

- checkpoint 保存当前会话连续状态；
- 向量检索用于从大量历史中按相关性召回片段；
- transcript 保存完整原始记录。

短中期对话连续性更适合 checkpoint + recent window。对话规模进一步扩大后，可以在此基础上增加检索，而不是用检索完全替代 checkpoint。

## 追问 11：压缩后的消息还能参与知识提取吗？

可以。`KnowledgeExtractor` 和 `TrajectoryCollector` 读取的是 canonical transcript，而不是模型请求中的压缩视图，因此仍能获得完整会话和工具轨迹。

## 追问 12：程序重启后怎么知道哪些消息已经压缩过？

Session 会同时恢复完整 transcript 和 checkpoint。Checkpoint 的 `coveredThroughMessageId` 指向最后一条已覆盖消息，装配器从该 ID 之后继续选择原始消息。

如果覆盖 ID 无法在 transcript 中找到，系统采用安全策略，不盲目删除消息，而是重新包含原始消息并重新评估预算。

## 追问 13：如何证明压缩没有修改原消息？

实现中摘要器只接收消息副本，`ChatSummarizer` 被重构为无副作用组件。测试会在摘要前后比较：

- message ID；
- role；
- content；
- tool calls；
- tool-call ID。

无论摘要成功还是失败，源 transcript 指纹都必须保持一致。

## 追问 14：这个方案最大的代价是什么？

主要有三个：

1. Transcript 持续增长，需要后续归档策略；
2. 结构化 checkpoint 和边界校验增加实现复杂度；
3. 字符级 token 估算比较保守，可能提前触发压缩。

但相对于“压缩后直接丢历史”的风险，这些成本是可控的，并且都可以独立演进。

# 面试回答中的关键术语

建议主动使用以下词汇：

- Canonical transcript / 权威会话记录
- Derived context / 派生上下文
- Structured checkpoint / 结构化检查点
- Atomic tool-call bundle / 原子工具调用链
- Two-phase validation / 两阶段校验
- Non-destructive fallback / 非破坏性降级
- Append-only / 追加式
- Source digest / 源摘要校验

# 不推荐的回答

不要只说：

> 超过 Token 后，我把前面的消息总结一下，然后删掉。

这个回答会让面试官继续追问：

- 摘要失败怎么办？
- 信息丢失怎么办？
- 工具调用被截断怎么办？
- 重启怎么恢复？
- 如何审计原始记录？

更好的表达是：

> 我没有删除历史消息，而是把完整 transcript 和模型工作上下文分离。旧消息由结构化 checkpoint 表示，最近 turn 与活动工具链原样保留；完整 transcript 独立持久化，用于恢复、审计和重新摘要。

# 对应代码

- `src/main/java/com/skcto/hermes/agent/Agent.java`
- `src/main/java/com/skcto/hermes/compress/ContextManager.java`
- `src/main/java/com/skcto/hermes/compress/TurnGrouper.java`
- `src/main/java/com/skcto/hermes/compress/CompressionService.java`
- `src/main/java/com/skcto/hermes/bean/ContextCheckpoint.java`
- `src/main/java/com/skcto/hermes/bean/Session.java`
- `src/main/java/com/skcto/hermes/manager/SessionManager.java`
- `src/test/java/com/skcto/hermes/compress/ContextManagerTest.java`
- `src/test/java/com/skcto/hermes/compress/ContextRestartTest.java`
