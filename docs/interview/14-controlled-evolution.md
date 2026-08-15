# 14 - 受控自进化：候选、审核与晋升

## 先定义“自进化”

当前项目不做在线训练，也不允许模型自动修改代码。更准确的定义是：

> 从运行轨迹提出可复用知识候选，经过证据核对和评测后，才允许晋升为正式 Memory 或 Skill。

当前已实现“提取与暂存”，尚未实现自动晋升；这是刻意的安全边界。

## 30 秒回答

> 早期方案会把 LLM 洞察经关键词过滤后直接写入 Memory，甚至自动保存 Skill，质量不可控。我把它改成候选隔离：KnowledgeExtractor 只提出 MEMORY/SKILL 候选，SQLite 保存 PENDING 状态、来源 session、证据消息、SHA-256 指纹和 occurrence。相同候选幂等聚合，生成失败不影响主会话，且没有自动批准入口。后续只有通过人工审核或离线 eval 的候选才能版本化晋升和回滚。

## 状态机

```mermaid
stateDiagram-v2
    [*] --> PENDING: 提取候选
    PENDING --> APPROVED: 证据核对 / Eval 通过
    PENDING --> REJECTED: 错误、一次性或无价值
    APPROVED --> ACTIVE: 显式晋升
    ACTIVE --> SUPERSEDED: 新事实替代
    ACTIVE --> REVOKED: 用户撤销或效果退化
```

当前代码只开放到 `PENDING`，表中预留 APPROVED/REJECTED 状态，但没有模型自批入口。

## 为什么 occurrence 不能直接代表正确

同一错误可能被重复总结。因此 occurrence 只是审核排序信号，需要与来源多样性、证据质量、时效和冲突状态结合。

## Skill 为什么比 Memory 更严格

Memory 影响模型认知，Skill 还会指导工具行为。Skill 晋升至少需要：

1. 脱敏和去除一次性参数；
2. 固定 eval cases；
3. 与旧版本比较任务成功率、调用次数和安全回归；
4. 版本化发布；
5. 小范围使用与 outcome 记录；
6. 指标退化时回滚。

“会话正常退出”不能当作成功标签。更可信的信号包括测试退出码、用户确认、是否发生返工、工具错误率和任务是否在预算内完成。

## 设计亮点

- 生成与批准职责分离；
- 候选带证据，可用 `session_search` 回查原文；
- 指纹幂等，重复出现只更新 occurrence；
- 候选存储失败不阻断主会话；
- 显式 `memory_save` 仍代表用户授权副作用；
- 正式知识未来必须可失效、替代和撤销。

## 代码定位

- `extract/KnowledgeExtractor.java`
- `manager/LearningCandidateManager.java`
- `bean/LearningCandidate.java`
- `bean/ExtractionResult.java`
- `agent/Agent.java`

## 简历表达

> 将“自进化”重构为可审计的提案—评测—晋升流程：自动提取结果仅进入带来源证据的 SQLite PENDING 候选表，通过指纹去重和 occurrence 聚合控制污染，并禁止生成者自动批准或直接改变 Agent 行为。
