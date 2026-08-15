# Context Management Specification

## Purpose

定义 Hermes 长对话中的权威 transcript、Turn 工具协议边界、Token 预算、结构化 checkpoint、非破坏性请求装配以及 Session 持久化与恢复要求。

## Requirements

> 本文件保留 OpenSpec 必需的英文结构标记；需求名称、正文和场景说明均已翻译为中文。

### Requirement: 权威 transcript 保护
系统 SHALL（必须）维护追加式权威 transcript，并且 SHALL NOT（不得）因为上下文压缩或模型请求装配而删除或修改 transcript 消息。

#### Scenario: 压缩成功
- **WHEN** 上下文管理器创建并应用压缩 checkpoint
- **THEN** 压缩前的每条 transcript 消息仍然可用，并保持 role、content、顺序和工具元数据不变

#### Scenario: 压缩失败
- **WHEN** 摘要过程抛出错误或生成无效候选
- **THEN** 权威 transcript 和之前已提交的 checkpoint 均保持不变

### Requirement: 基于预算的上下文装配
系统 SHALL（必须）使用明确的输入预算装配模型请求；该预算由模型上下文窗口、预留输出 token、工具定义、system 上下文和安全余量共同计算。

#### Scenario: 请求接近触发阈值
- **WHEN** 序列化请求的估算 token 超过配置的压缩触发阈值
- **THEN** 系统在发送请求前，将符合条件的已完成 turn 压缩至接近配置目标值

#### Scenario: 活动内容本身超过预算
- **WHEN** system 上下文与受保护活动 turn 无法装入硬输入预算
- **THEN** 系统返回受控的上下文过大错误，并且不删除 transcript 数据

### Requirement: 保护最近对话轮次
除非硬预算无法容纳，系统 SHALL（必须）在每次模型请求中逐字保留配置数量的最近已完成 turn 和整个活动 turn。

#### Scenario: 压缩较早轮次
- **WHEN** 对受保护窗口之前的已完成 turn 进行摘要
- **THEN** 受保护 turn 的原始消息内容和顺序保持不变

#### Scenario: 保留最新用户请求
- **WHEN** 用户提交请求后发生压缩
- **THEN** 该用户请求在模型请求中逐字节保持不变

### Requirement: 原子工具调用 bundle
系统 MUST（必须）将包含 tool calls 的 assistant 消息及其全部对应 tool 结果视为不可拆分的协议 bundle。

#### Scenario: 工具调用轮次之间发生压缩
- **WHEN** assistant 工具调用及其结果属于当前活动 turn
- **THEN** 模型请求按照协议顺序包含 assistant 工具调用消息和每一条匹配的 tool 结果

#### Scenario: 已完成工具 turn 进入压缩范围
- **WHEN** 包含工具调用的已完成 turn 跨过 checkpoint 边界
- **THEN** 整个 turn 要么由 checkpoint 表示，要么逐字保留，绝不能只包含其中一部分

### Requirement: 无副作用的结构化摘要
系统 SHALL（必须）在不修改源消息的情况下生成带版本的结构化 checkpoint，并记录其 transcript 覆盖范围和源身份摘要。

#### Scenario: 生成候选 checkpoint
- **WHEN** 对符合条件的已完成 turn 进行摘要
- **THEN** 候选包含 schema 版本、覆盖截止消息 ID、源摘要、token 估算和结构化会话状态字段

#### Scenario: 摘要后检查源消息
- **WHEN** 摘要成功或失败
- **THEN** 源消息的 role、content、tool calls 和 tool-call ID 与摘要前完全相同

### Requirement: 校验并原子应用 checkpoint
系统 SHALL（必须）仅在覆盖范围、源身份、受保护 turn、工具 bundle 完整性和目标预算全部校验通过后应用新 checkpoint。

#### Scenario: 候选通过校验
- **WHEN** checkpoint 的每项校验均成功
- **THEN** 系统原子地使用候选替换旧 checkpoint

#### Scenario: 候选校验失败
- **WHEN** 任一必需校验失败
- **THEN** 系统拒绝候选、保留旧 checkpoint，并使用非破坏性的请求上下文降级方案

### Requirement: 协议完整的会话持久化
系统 SHALL（必须）分别持久化权威 transcript 和压缩 checkpoint，并保存稳定消息 ID、role、content、tool calls、tool-call ID、timestamp 及 checkpoint 元数据。

#### Scenario: 压缩后保存会话
- **WHEN** 系统使用过压缩模型上下文并持久化会话
- **THEN** 会话文件仍包含全部权威 transcript 消息，而不是只包含压缩后的请求视图

#### Scenario: 恢复会话
- **WHEN** 从磁盘加载协议完整的会话
- **THEN** transcript 顺序、工具调用关系和 checkpoint 覆盖范围均被恢复

#### Scenario: 恢复旧版会话
- **WHEN** 加载旧版 role/content/timestamp 会话
- **THEN** 系统按顺序分配稳定 ID、保留所有可用内容，并将缺失的工具元数据和 checkpoint 数据视为空

### Requirement: 安全写入会话
系统 SHALL（必须）通过临时文件和替换操作写入会话更新，使中断的写入不会破坏最后一个有效会话。

#### Scenario: 替换成功
- **WHEN** 序列化和临时文件写入成功完成
- **THEN** 新会话原子替换旧会话文件

#### Scenario: 写入失败
- **WHEN** 序列化、临时写入或替换失败
- **THEN** 之前的有效会话仍然可读，并记录失败日志

### Requirement: 分离 token 配置语义
系统 SHALL（必须）区分模型上下文窗口容量和最大输出 token，并且 SHALL NOT（不得）把旧输出 token 配置用作输入上下文上限。

#### Scenario: 存在新配置
- **WHEN** 分别配置上下文窗口和输出 token
- **THEN** 上下文管理器使用两个独立值计算预算

#### Scenario: 只存在旧版 max_tokens
- **WHEN** 现有配置只包含 `model.max_tokens`
- **THEN** 系统将其解释为输出 token 上限，并为上下文窗口使用安全默认值
