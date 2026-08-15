## ADDED Requirements

### Requirement: 显式会话生命周期
系统 SHALL 明确区分新建会话和恢复已有会话；恢复操作不得在目标会话不存在或不可读取时静默创建空会话。

#### Scenario: 新建默认 CLI 会话
- **WHEN** 用户启动聊天且未指定恢复目标
- **THEN** 系统创建新的唯一 session ID，并在用户可见输出中显示该 ID

#### Scenario: 恢复不存在的会话
- **WHEN** 用户请求恢复一个不存在的 session ID
- **THEN** 系统返回明确的“会话不存在”错误，且不创建同名空会话文件

#### Scenario: 会话文件不可读取
- **WHEN** 用户请求恢复的会话文件损坏或读取失败
- **THEN** 系统返回受控错误并保留原文件，不得用空会话覆盖该文件

### Requirement: 首条新消息前恢复上下文
系统 MUST 在已恢复 Agent 接收首条新用户消息之前，恢复该会话的权威 transcript 和最新有效 checkpoint，并使用恢复后的状态装配模型请求。

#### Scenario: 恢复普通对话
- **WHEN** 已有会话包含多轮 user 和 assistant 消息，用户恢复会话后发送新消息
- **THEN** 首次模型请求包含恢复后的会话状态和该条新消息，消息顺序与持久化顺序一致

#### Scenario: 恢复压缩后的对话
- **WHEN** 已有会话包含完整 transcript 和覆盖其中早期消息的 checkpoint
- **THEN** 系统恢复 checkpoint，并以 checkpoint 加覆盖范围之后消息的方式装配首次模型请求

#### Scenario: 恢复工具调用对话
- **WHEN** 已有会话包含 assistant tool calls 及其匹配的 tool-call ID 和结果
- **THEN** 系统逐项恢复工具调用元数据和顺序，不产生孤立的工具调用或工具结果

### Requirement: 恢复状态校验与安全降级
系统 SHALL 在使用持久化 checkpoint 前验证其 schema、覆盖消息边界和 transcript 关联关系；无效 checkpoint 必须被忽略，权威 transcript 必须保持可用且不被修改。

#### Scenario: checkpoint 覆盖消息不存在
- **WHEN** checkpoint 的 covered-through message ID 不存在于已恢复 transcript
- **THEN** 系统忽略该 checkpoint，并从完整 transcript 构造上下文，不丢弃任何持久化消息

#### Scenario: checkpoint 有效
- **WHEN** checkpoint schema 和覆盖边界均与已恢复 transcript 一致
- **THEN** 系统使用 checkpoint，且不重新摘要已经覆盖的消息

### Requirement: 已完成 turn 的持久化边界
系统 SHALL 在每个产生最终 assistant 响应的完整 turn 结束时，原子持久化 transcript 和 checkpoint；进程中断不得破坏此前最后一次有效持久化状态。

#### Scenario: 完整 turn 结束
- **WHEN** Agent 为用户请求产生不再包含 tool calls 的最终 assistant 响应
- **THEN** 系统在返回或发送该响应时持久化该完整 turn 以及当前 checkpoint

#### Scenario: 工具循环完成
- **WHEN** 一个 turn 经历一轮或多轮 assistant tool calls 和 tool results 后产生最终响应
- **THEN** 系统持久化整个协议完整的 turn，不仅保存最终 assistant 文本

#### Scenario: 持久化写入中断
- **WHEN** 新状态写入在替换会话文件前失败
- **THEN** 上一次完整且有效的会话文件仍然可恢复
