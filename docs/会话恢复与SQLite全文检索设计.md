# 会话恢复与 SQLite 全文检索设计

## 1. 这次改造解决什么问题

旧实现把每个会话保存成一个 JSON 文件。它适合原型，但长期使用会暴露三个问题：

1. JSON 只能按会话 ID 整体读取，无法高效搜索“以前聊过的某个细节”；
2. 会话正文、上下文摘要和未来的长期记忆各自演进后，文件读写很难提供跨数据的一致性保证；
3. 保存失败、进程中断或索引更新失败时，容易出现“能恢复的内容”和“能搜索到的内容”不一致。

本次改造的目标不是把 JSON 机械地换成数据库，而是建立以下不变量：

- **完整 turn 才提交**：失败的半轮对话不会进入可恢复状态；
- **原始消息不被摘要覆盖**：checkpoint 只是模型请求的派生视图，不是历史正文；
- **恢复状态与搜索索引原子更新**：两者要么一起成功，要么一起回滚；
- **旧数据无损迁移**：导入成功也不删除 JSON，方便回退和人工核对；
- **搜索对中文可用**：不能依赖按空格分词。

飞书等平台入口不在本阶段范围内。核心 Agent 和 CLI 先形成可验证的闭环，避免平台适配干扰会话语义。

## 2. 总体架构

```mermaid
flowchart LR
    A["Agent 完成一个完整 turn"] --> B["SessionManager 生命周期门面"]
    B --> C["SqliteSessionStore 事务"]
    C --> D["sessions 聚合快照"]
    C --> E["messages 原始消息投影"]
    C --> F["message_search FTS5 投影"]
    G["旧 JSON 文件"] -->|"幂等导入，保留源文件"| B
    H["session_search 工具"] --> B
    B -->|"原始命中消息"| H
```

各层职责如下：

| 层 | 主要职责 | 不负责什么 |
|---|---|---|
| `Agent` | 判断 turn 是否完成，选择提交或回滚 | 不拼 SQL，不负责迁移 |
| `SessionManager` | NEW/RESUME 生命周期、活动会话缓存、JSON 迁移、搜索门面 | 不实现 FTS 细节 |
| `SqliteSessionStore` | schema、事务、聚合读写、搜索投影 | 不判断业务 turn 是否完整 |
| `SessionTool` | 把搜索能力暴露为 `session_search` | 不直接管理连接 |

这里没有为了“面向接口”而增加空接口。当前真正的变化点是存储实现，因此把它提取为独立类；生命周期规则仍集中在 `SessionManager`，避免规则散落。

## 3. 为什么采用“聚合快照 + 查询投影”

### 3.1 `sessions` 是恢复事实

`sessions.payload_json` 保存 `Session.toJson()` 的完整结果，包括：

- 原始 user、assistant、tool 消息；
- message ID、tool call 和 tool call ID；
- checkpoint；
- metadata 和平台相关的可选字段。

恢复时直接通过 `Session.fromJson()` 重建聚合，可以复用已经验证过的协议兼容逻辑。这样不会在第一次引入 SQLite 时同时重写整套序列化规则，降低迁移风险。

### 3.2 `messages` 和 FTS5 是可重建投影

`messages` 按 `session_id + seq` 保存消息顺序，`message_search` 只负责全文检索。它们都能由聚合快照重新生成，因此不是第二份业务事实。

这种设计类似轻量级 CQRS：

- 写模型优先保证会话能够正确恢复；
- 读模型针对跨会话检索优化；
- 两者仍位于单个 SQLite 事务中，不引入最终一致性的复杂度。

与把每个 Session 字段全部规范化相比，这个方案牺牲了少量字段级 SQL 查询能力，却保留了清晰的兼容边界。等后续确实需要按用户、标签或时间做复杂统计时，再将常用字段提升为独立列，而不是预先设计大量暂时不用的表。

## 4. 数据表与版本管理

数据库位于：

```text
<HERMES_HOME>/memory/hermes.db
```

核心 schema 可以简化理解为：

```sql
CREATE TABLE sessions (
    id            TEXT PRIMARY KEY,
    last_activity INTEGER NOT NULL,
    platform      TEXT,
    payload_json  TEXT NOT NULL
);

CREATE TABLE messages (
    session_id TEXT NOT NULL,
    seq        INTEGER NOT NULL,
    message_id TEXT NOT NULL,
    role       TEXT NOT NULL,
    content    TEXT,
    timestamp  INTEGER NOT NULL,
    PRIMARY KEY (session_id, seq),
    FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE
);

CREATE VIRTUAL TABLE message_search USING fts5(
    content,
    session_id UNINDEXED,
    message_id UNINDEXED,
    role UNINDEXED,
    timestamp UNINDEXED,
    tokenize='trigram'
);
```

`PRAGMA user_version` 记录 schema 版本。程序拒绝打开高于自身支持版本的数据库，避免旧程序把新结构误读后覆盖。

连接启用以下策略：

- `foreign_keys=ON`：保护会话与消息投影的引用关系；
- `busy_timeout=5000`：短暂写锁竞争时等待，而不是立即失败；
- `journal_mode=WAL`：读写并发更适合 CLI 和未来后台任务同时访问的场景。

## 5. 写入事务与“失败不丢语义”

一次 `saveSession` 的事务顺序是：

1. upsert `sessions` 聚合快照；
2. 删除该会话的旧 `messages` 投影；
3. 删除该会话的旧 FTS5 投影；
4. 按顺序写入全部原始消息；
5. 为非空正文重建 FTS5 文档；
6. commit。

任意一步失败都执行 rollback。因此不会出现以下状态：

```text
错误状态 A：恢复能看到新消息，但搜索不到
错误状态 B：搜索能看到新消息，但恢复仍是旧内容
错误状态 C：工具调用只保存了一半
```

这里有两道不同层次的事务边界：

- **业务边界**：`Agent` 只在完整 user → assistant/tool → final assistant turn 后提交；
- **存储边界**：SQLite 把聚合快照和搜索投影原子提交。

业务边界保证“写什么是正确的”，数据库边界保证“正确内容不会只写一半”。二者不能互相替代。

测试通过一个受控的 `beforeCommit` 故障注入点，在真正 commit 前抛出异常，然后重新打开数据库验证：旧 transcript 仍存在，旧关键词仍能搜到，新关键词不可见。这个测试验证的是外部可观察语义，而不仅是方法返回了 `false`。

## 6. JSON 如何无损迁移

程序启动时扫描两个历史位置：

```text
<HERMES_HOME>/memory/sessions/*.json
<HERMES_HOME>/memory/memory/sessions/*.json
```

迁移规则：

1. SQLite 已存在相同 session ID 时跳过，因此可重复启动；
2. 当前目录优先于早期误生成的双 `memory` 目录；
3. 只有完整解析并成功提交到 SQLite 才视为导入成功；
4. 无论成功还是失败，都不删除、不修改原 JSON；
5. 损坏文件记录告警，严格 RESUME 时返回 `LOAD_FAILED`，不伪装成空会话。

保留源文件会占用一点磁盘，但迁移属于低频操作，可靠回退比立即清理更重要。未来可以增加显式的 `migration verify` 和用户确认后的归档命令，而不应在首次启动时自动删除。

## 7. 中文全文搜索

### 7.1 为什么不用默认 tokenizer

英文通常用空格分词，而中文句子没有天然空格。默认 tokenizer 很难让“事务边界”命中“我们决定使用事务边界保护完整语义”。

FTS5 的 trigram tokenizer 将文本按连续三个 Unicode 字符建立索引，适合中英文子串检索。查询长度不少于三个 Unicode code point 时，系统使用 FTS5：

- 用 `bm25` 排序；
- 用 `highlight` 标记命中片段；
- 可按 `session_id` 过滤；
- limit 被限制到 1—20，防止把大量历史重新塞进上下文。

trigram 无法可靠处理少于三个字符的查询。因此一到两个字符使用带转义的 `LIKE` 回退。短查询通常选择性较差，这个回退强调正确性而非极致性能。

### 7.2 为什么搜索原始消息而不是 checkpoint

checkpoint 的任务是压缩模型输入，必然省略细节。如果只索引 checkpoint，搜索仍然无法挽回摘要丢失的信息。

本项目始终保留两种数据：

```text
完整 transcript：持久化、可恢复、可搜索，是事实
ContextCheckpoint：可替换的派生状态，只用于控制模型输入预算
```

所以即使某条消息已经被 checkpoint 覆盖，`session_search` 仍能返回原文。这是“压缩不等于遗忘”的关键。

## 8. `session_search` 工具协议

模型可调用：

```json
{
  "query": "事务边界",
  "session_id": "可选会话ID",
  "limit": 5
}
```

返回结构包含查询、结果数量，以及每条命中的：

- `sessionId`
- `messageId`
- `role`
- `snippet`
- `timestamp`
- `score`

搜索工具只返回候选原文，不自动把所有命中写入长期记忆。检索和记忆写入必须分开：前者是读取事实，后者是带副作用的知识治理动作。

## 9. 关键测试矩阵

| 场景 | 验证点 |
|---|---|
| 进程重启 | transcript、工具调用元数据和 checkpoint 完整恢复 |
| 新会话保存 | 创建 `hermes.db`，不再生成新 JSON |
| commit 前故障 | 聚合与搜索投影同时回滚 |
| 当前 JSON 迁移 | 数据导入、源文件保留、重复启动不重复消息 |
| 双 `memory` 旧目录 | 仍可发现并导入 |
| 损坏 JSON | 严格恢复受控失败，源文件原样保留 |
| 中文长查询 | trigram 子串命中与高亮 |
| 中文短查询 | `LIKE` 回退正确命中 |
| 会话过滤 | 只返回目标 session |
| checkpoint 覆盖历史 | 原始被覆盖消息仍可搜索 |
| 工具注册 | `session_search` 出现在工具注册表并返回结构化 JSON |

## 10. 面试中可以怎样讲

可以用下面这段主线概括：

> 我没有把上下文摘要当作历史存储，因为摘要是有损派生数据。系统保留完整协议消息作为会话事实，checkpoint 只用于构造模型请求。持久化从单文件 JSON 演进为 SQLite 后，我采用聚合快照加查询投影：快照负责可靠恢复，逐条消息和 FTS5 负责跨会话检索，三者在同一事务提交。针对中文没有空格分词的问题，使用 trigram，短于三个字符时回退 LIKE。旧 JSON 采用幂等、只读导入并保留源文件。测试不仅覆盖正常重启，还在 commit 前注入故障，验证恢复状态和搜索索引一起回滚。

常见追问与回答：

**为什么不直接只存规范化消息表？**  
第一阶段优先保证已有 Session 序列化的兼容性和恢复语义。聚合 JSON 让升级面更小，消息表作为可重建投影支持检索。后续有明确字段查询需求时再提升字段，而不是一次性重写所有持久化协议。

**为什么不用向量数据库？**  
当前需求首先是准确找回用户提到的原词、路径、错误信息和技术决策。FTS5 本地、可事务提交、没有额外服务，确定性也更适合回归测试。语义向量检索可以作为第二路召回，但不应替代原文搜索。

**数据库事务已经存在，为什么 Agent 还要回滚不完整 turn？**  
数据库只能保证一批 SQL 原子执行，无法判断 assistant 的工具链是否完成。Agent 的业务事务先决定合法提交边界，SQLite 再保证这个合法状态不会部分落盘。

**下一步怎么演进？**  
先为 checkpoint 建立质量评测和可解释校验，再设计带来源、置信度、生命周期和冲突处理的长期记忆。会话搜索作为事实回溯层，为这两步提供可验证的原始证据。
