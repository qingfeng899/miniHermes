## 1. 配置与核心模型

- [x] 1.1 为上下文窗口、最大输出 token、触发比例、目标比例、最近 turn 数量和安全余量添加独立配置及默认值；仅将 `model.max_tokens` 保留为旧版输出 token 别名。
- [x] 1.2 添加配置测试，覆盖新配置、缺失配置、非法范围和旧版兼容行为。
- [x] 1.3 引入协议完整的持久化 transcript 消息，包含稳定消息 ID、timestamp、content、tool calls 和 tool-call ID。
- [x] 1.4 引入带版本的 `ContextCheckpoint` 模型，包含覆盖消息 ID、源摘要、token 估算、创建时间和结构化会话状态字段。

## 2. 会话持久化与迁移

- [x] 2.1 重构 `Session` 序列化，分别保存权威 transcript 和 checkpoint；压缩时不得截断或改写 transcript 消息。
- [x] 2.2 实现旧版 role/content/timestamp 会话文件的兼容加载，并按顺序生成确定性消息 ID。
- [x] 2.3 将 `SessionManager` 保存流程改为临时文件加替换操作，失败时保留之前的有效文件。
- [x] 2.4 添加持久化测试，覆盖协议完整往返、旧版迁移、压缩后 transcript 保留和写入失败恢复。

## 3. Turn 边界与 Token 预算

- [x] 3.1 实现 turn 分组：从 user 消息开始，将 assistant 工具调用、匹配的 tool 结果和最终 assistant 回复保存在同一原子单元中。
- [x] 3.2 校验孤立、缺失、重复或顺序错误的 tool 结果，并保护活动中的未完成 turn 不被压缩。
- [x] 3.3 引入 `TokenEstimator` 抽象，对序列化消息、system 上下文和工具定义进行保守估算。
- [x] 3.4 实现输入预算计算，并根据触发比例、目标比例和最近 turn 配置选择受保护 turn 与可压缩的旧 turn。
- [x] 3.5 添加 turn 分组、多工具 bundle、活动 turn、token 预算边界和活动内容过大的单元测试。

## 4. 安全 Checkpoint 生成

- [x] 4.1 将 `ChatSummarizer` 重构为无副作用组件，不得修改源消息的 role、content 或工具元数据。
- [x] 4.2 更新 LLM 压缩流程，以较低且稳定的 temperature 生成结构化 checkpoint，并准确保留事实、决策、约束、路径、标识符和待解决问题。
- [x] 4.3 基于旧 checkpoint 和新进入压缩范围的已完成 turn，实现增量候选生成。
- [x] 4.4 实现候选校验，覆盖单调前进的范围、源摘要、受保护 turn 一致性、工具 bundle 完整性、非空结构化状态和目标预算。
- [x] 4.5 实现 checkpoint 原子替换和非破坏性降级；失败时保留旧 checkpoint，并只从当前请求中省略最早的可压缩 turn。
- [x] 4.6 添加测试，证明摘要不会修改输入、无效候选会被拒绝、重复压缩保留关键状态，并且失败不会改变 transcript/checkpoint。

## 5. Agent 上下文装配

- [x] 5.1 新增上下文装配器，由当前 system prompt、明确分隔的 checkpoint、受保护最近 turn 和活动 turn 生成临时模型请求。
- [x] 5.2 重构 `Agent.processUserMessage`，将所有事件追加到权威 transcript，并只向 `ModelClient` 发送临时装配的请求消息。
- [x] 5.3 删除破坏性的 `conversationHistory.clear()/addAll(compressed)` 行为，并禁止在未完成的工具 bundle 内执行压缩。
- [x] 5.4 更新会话持久化、轨迹收集和知识提取，使其读取权威 transcript，而不是压缩后的请求视图。
- [x] 5.5 当 system 上下文与活动 turn 超过硬输入预算时，返回受控的上下文过大结果。

## 6. 回归验证与清理

- [x] 6.1 添加端到端回归测试，验证压缩后最近 assistant 回复和 tool 结果仍然可见，最新 user 请求逐字节保持不变。
- [x] 6.2 添加重启测试，验证多次压缩后能够恢复完整 transcript 和 checkpoint。
- [x] 6.3 在全部调用方迁移后，删除或弃用旧的破坏性压缩路径和误导性的固定阈值。
- [x] 6.4 运行 `mvn test` 和 `mvn clean package`，并记录新的上下文配置项和迁移行为。
