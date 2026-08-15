# 12 - SQLite 会话恢复与全文检索

## 30 秒回答

> 我把 Session 从单文件 JSON 升级为 SQLite，采用“聚合快照 + 查询投影”：`sessions.payload_json` 负责协议完整恢复，`messages` 和 FTS5 负责逐条历史查询，三者在同一事务更新。旧 JSON 只做幂等、无损导入，源文件不删除。中文查询使用 trigram tokenizer，少于三个字符时回退 LIKE；即使消息已经被 checkpoint 覆盖，也能通过 `session_search` 找回原文。

## 核心结构

```mermaid
flowchart LR
    A["Agent 完成完整 Turn"] --> B["SessionManager"]
    B --> C["SqliteSessionStore 事务"]
    C --> D["sessions 聚合快照"]
    C --> E["messages 查询投影"]
    C --> F["message_search FTS5"]
    G["旧 JSON"] -->|"幂等导入，保留源文件"| B
    H["session_search"] --> B
```

## 为什么不只用规范化消息表

第一阶段优先保持已有 `Session.toJson()/fromJson()` 的协议兼容，避免在更换存储时同时重写 tool calls、checkpoint 和 metadata 的序列化。聚合 JSON 是恢复事实，消息表是可重建查询投影；未来出现字段级统计需求时，再将高频字段提升为列。

## 事务写入顺序

1. upsert Session 聚合；
2. 删除该 Session 的旧消息与旧 FTS 投影；
3. 按 seq 写入全部原始消息；
4. 重建非空正文的 FTS 文档；
5. commit；任一步失败则 rollback。

这里有两层事务：

- Agent 业务事务：只提交完整 user → tool chain → final assistant Turn；
- SQLite 存储事务：保证聚合与搜索投影不会部分成功。

## 中文搜索

- 三个及以上 Unicode code point：FTS5 trigram + BM25 + highlight；
- 一至两个字符：转义后的 LIKE 回退；
- 可按 session ID 过滤；
- limit 限制在 1～20；
- 搜索原始消息，而不是有损 checkpoint。

## 故障语义

通过 `beforeCommit` 故障注入，在提交前抛出异常并重新打开数据库，验证：

- 旧 transcript 仍可恢复；
- 旧关键词仍可搜索；
- 新关键词不可见；
- 方法返回失败，不产生半提交。

## 常见追问

### 为什么保留旧 JSON？

迁移是低频操作，可靠回退比立即节省少量空间更重要。损坏 JSON 会告警，严格 RESUME 返回 `LOAD_FAILED`，不会伪装成空会话。

### 为什么不用 Elasticsearch？

这是单机 CLI，SQLite 没有外部服务，能与 Session 在一个事务里提交，也更容易测试。当前规模下比引入分布式搜索系统更合适。

### FTS 和语义向量搜索如何选择？

路径、错误信息、版本和技术决策首先需要精确原文召回。向量检索可以作为第二路召回，但不能替代确定性的原文搜索。

## 代码定位

- `manager/SessionManager.java`
- `manager/SqliteSessionStore.java`
- `tool/SessionTool.java`
- `bean/SessionSearchResult.java`

## 简历表达

> 使用 SQLite 事务化持久化 Session 聚合、逐条消息投影和 FTS5 索引，支持严格恢复、中文 trigram 全文检索与旧 JSON 无损迁移，并通过 commit 前故障注入验证恢复状态和搜索索引同步回滚。
