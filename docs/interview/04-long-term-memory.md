# 04 - 长期记忆：现状、候选隔离与演进路线

## 面试时先说结论

> 当前系统把会话原文、上下文 checkpoint、学习候选和正式记忆分成不同层级。自动提取结果不会直接修改正式记忆或技能，而是以 `PENDING` 候选写入 SQLite，并保存来源 session 和证据 message IDs。现有 `MEMORY.md`、`USER.md` 仍承担显式保存的运行记忆，下一步才是将正式记忆升级为有来源、可失效、按需召回的结构化 claim。

不要再说：

> LLM 提取洞察后，通过关键词过滤自动写入长期记忆，并自动创建技能。

这已经不是当前行为。

---

## 一、四层数据模型

| 数据层 | 是否权威事实 | 是否自动生效 | 用途 |
|---|---:|---:|---|
| Session transcript | 是 | 作为历史可搜索 | 恢复、审计、重新摘要 |
| ContextCheckpoint | 否，可重建 | 只影响当前 Session 的模型输入 | 控制上下文预算 |
| LearningCandidate | 否，待验证提案 | 否 | 等待审核、评测或拒绝 |
| Memory / Skill | 经确认的运行知识 | 是 | 跨会话推理或工作流复用 |

核心原则：

```text
会话里出现过 ≠ 值得长期记住 ≠ 可以改变 Agent 行为
```

---

## 二、当前正式记忆层

`MemoryManager` 仍管理两个用户可读写的文件：

```text
<HERMES_HOME>/memories/MEMORY.md
<HERMES_HOME>/memories/USER.md
```

- `MEMORY.md`：项目环境、固定规则、可复用事实；
- `USER.md`：用户偏好和个人信息；
- 显式 `memory_save` 表示当前任务或用户授权的直接写入；
- 搜索是纯读操作，不改变文件顺序；
- 超出字符容量时原子拒绝写入，返回现有条目供 Agent 显式整理；
- 替换和删除要求子串唯一匹配，避免模糊指令误改多条记忆；
- 写入前检查不可见 Unicode 和常见 Prompt Injection 模式。

当前不足也要坦诚：

- 正式记忆仍是字符串条目，没有独立 ID、来源、置信度和有效期；
- 运行时主要是全量注入 system prompt，相关性不足；
- 显式整理仍依赖 Agent 正确判断条目价值；
- 字符串替换仍无法完整表达事实更新和冲突关系。

---

## 三、自动学习为什么只能产生候选

旧方案让 `KnowledgeExtractor` 同时承担“生成”和“批准”：模型输出经过长度、关键词粗筛后直接进入 Memory，技能候选也可能直接持久化。

风险在于：

1. 关键词命中不等于长期价值；
2. 没有证据定位，无法核对候选来源；
3. 模型可能把一次性状态概括成永久事实；
4. 错误记忆进入 system prompt 后会跨会话放大；
5. 技能会影响工具行为，风险高于普通记忆。

所以当前链路改为：

```mermaid
flowchart LR
    A["完整 Session transcript"] --> B["KnowledgeExtractor"]
    B --> C["MEMORY / SKILL 候选"]
    C --> D["LearningCandidateManager"]
    D --> E["SQLite：PENDING"]
    E --> F["未来：人工审核或离线评测"]
    F -->|"通过"| G["正式 Memory / Skill"]
    F -->|"拒绝"| H["REJECTED 审计记录"]
```

生成者不能审批自己的输出。当前代码故意没有自动批准路径。

---

## 四、LearningCandidate 保存什么

`learning_candidates` 表包含：

| 字段 | 作用 |
|---|---|
| `id` | 候选稳定标识 |
| `kind` | `MEMORY` 或 `SKILL` |
| `content` | 候选内容 |
| `source_session_id` | 来源会话 |
| `evidence_message_ids_json` | 可回查的证据消息 |
| `fingerprint` | 类型与规范化内容的 SHA-256 |
| `status` | `PENDING` / `APPROVED` / `REJECTED` |
| `occurrence_count` | 相同候选重复出现次数 |
| `created_at` / `last_seen_at` | 创建和最近出现时间 |

相同候选再次出现时，不创建重复记录，而是累加 `occurrence_count`。重复出现可以作为未来审核排序的信号，但不能自动等价为正确。

---

## 五、30 秒回答

> 我把长期记忆改造成分层体系。Session 原文是证据，checkpoint 是可重建摘要，自动提取只生成 LearningCandidate。候选默认 PENDING，保存来源 session、证据消息、指纹和出现次数，不会自动进入 system prompt，也不会自动创建 Skill。这样把模型生成与行为变更隔离开，后续可以接人工审核或离线 eval。当前 Markdown Memory 仍保留给显式授权写入，避免一次改造同时改变用户编辑和运行时注入语义。

## 六、常见追问

### 为什么不用向量数据库？

当前首要问题是知识治理，不是召回算法。把没有来源、无法失效的低质量字符串搬进向量库，只会让错误更难发现。先建立证据、状态和审核，再考虑关键词与向量混合召回。

### 为什么还保留 Markdown Memory？

它可读、可编辑，并且已有显式工具依赖。当前先切断低质量自动写入，再逐步迁移正式记忆，风险更小。

### 为什么取消 LRU，而不是换成 FIFO？

LRU 把访问频率误当成长期价值，FIFO 则把写入时间误当成价值，两者都会静默删除可能仍然重要的事实。当前改为容量满时拒绝写入并返回全部现有条目，由 Agent 显式合并或删除；完整历史由 Session 搜索承担。

### 正式记忆下一版需要哪些字段？

至少需要：原子 claim、type、scope、来源证据、confidence、ACTIVE/SUPERSEDED/EXPIRED/REVOKED 状态、有效期、最近确认时间和 supersedes 关系。

### 如何证明“自进化”有效？

不能统计生成数量，要对照关闭/开启正式记忆或技能后的任务成功率、工具调用数、Token 成本、错误记忆率和 Skill 误用率。候选产生只是数据收集，不等于能力提升。

---

## 七、代码定位

- `extract/KnowledgeExtractor.java`：提取并登记候选；
- `manager/LearningCandidateManager.java`：SQLite 候选存储与指纹聚合；
- `bean/LearningCandidate.java`：候选数据结构；
- `manager/MemoryManager.java`：当前正式 Markdown 记忆；
- `tool/MemoryTool.java`：显式记忆操作。

## 八、推荐简历表达

> 将自动学习改造为受控的“提取—暂存—审核—晋升”链路：LLM 生成的记忆/技能提案仅进入 SQLite PENDING 候选表，记录来源会话和证据消息，并通过 SHA-256 指纹幂等聚合，避免生成者直接修改运行时知识。
