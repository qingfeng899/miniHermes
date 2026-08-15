## Context（背景）

Hermes 当前使用同一个可变的 `conversationHistory` 列表，同时承担权威会话记录和模型请求上下文两种职责。`ContextCompressor` 会在压缩后替换该列表，`ChatSummarizer` 会在评分时修改源消息，随后 `persistSession` 又会使用缩减后的列表覆盖会话文件。压缩还会在每一轮工具调用前执行，因此正在进行的 assistant 工具调用及其 tool 结果可能被拆分或删除。此外，虽然 API 将 `model.max_tokens` 用作输出上限，现有实现却把它当作输入上下文上限。

本变更横跨 Agent 编排、消息模型、压缩、配置和持久化模块。实现必须继续兼容 OpenAI 风格的角色及工具调用顺序，同时兼容只包含 role/content/timestamp 的旧版会话 JSON。

## Goals / Non-Goals（目标与非目标）

**目标：**

- 保存可恢复的追加式 transcript，并使其独立于模型上下文压缩。
- 在明确的输入预算内装配每次模型请求，同时逐字保留当前活动轮次。
- 将一个用户轮次及其 assistant/tool 序列视为不可拆分的压缩边界。
- 使摘要过程无副作用、结构化、可校验、可增量更新并能安全替换。
- 持久化足够的消息元数据，以恢复工具调用关系和压缩 checkpoint。
- 为旧配置和旧会话提供保守默认值及向后兼容加载能力。

**非目标：**

- 更换外部 Chat Completions 服务商或工具注册协议。
- 实现向量检索或远程会话数据库。
- 替换现有长期记忆和技能系统。
- 在没有模型 tokenizer 时保证与服务商完全一致的 token 计数。

## Decisions（设计决策）

### 1. 分离权威 transcript 与派生请求上下文

`Agent` 将所有会话事件追加到权威 transcript，压缩过程不得替换该记录。上下文管理器根据当前 system prompt、可选 checkpoint 和选定的 transcript 轮次构造临时请求列表。持久化时分别保存 transcript 和 checkpoint。

曾考虑继续替换 `conversationHistory`，并把被移除的消息归档到其他位置。但这会保留两条可变数据路径，使失败恢复更加困难，因此不采用。

### 2. 将完整对话轮次建模为原子单元

一个 turn 从 user 消息开始，包含后续所有 assistant 工具调用、匹配的 tool 结果以及最终 assistant 回复。只有受保护最近窗口之前、已经完成的 turn 才能进入摘要。活动 turn 和每个 assistant/tool bundle 必须逐字保留并维持协议顺序。

曾考虑按单条消息的 token 边界截断。该方案更简单，但可能生成非法工具调用序列，因此不采用。

### 3. 保存带版本的结构化 checkpoint

checkpoint 包含 schema 版本、最后覆盖的 transcript 消息 ID、源摘要、估算 token 数、创建时间，以及目标、事实、决策、约束、已完成操作、待解决问题、用户偏好和重要工具结果等结构化字段。checkpoint 以明确分隔的会话状态块注入首个 system 上下文，而不是伪装成历史 assistant 回复。

checkpoint 采用增量生成方式：将旧 checkpoint 与新进入压缩范围的完整 turn 合并。如果后续监控发现摘要漂移，可再加入从权威 transcript 周期性重建 checkpoint 的机制。

### 4. 使用经过校验的两阶段压缩

摘要器接收不可变快照，返回候选 checkpoint，不得修改源消息。提交前，上下文管理器必须验证覆盖范围单调前进、必需字段和源摘要存在、受保护 turn 逐字不变、工具 bundle 完整，并确认装配后的请求满足预算。只有全部校验通过，才原子替换 checkpoint。

如果 LLM 摘要失败或候选校验失败，继续使用旧 checkpoint。装配器可以只在当前请求中省略最早的已完成 turn，但必须继续将其保存在 transcript 中。如果 system 上下文与活动 turn 本身已经超过硬预算，Agent 返回受控的上下文过大错误，不删除数据。

### 5. 使用明确的输入预算配置

新增并区分 `model.context_window`、`model.max_output_tokens`、`context.trigger_ratio`、`context.target_ratio`、`context.recent_turns` 和 `context.safety_tokens`。可用输入预算等于上下文窗口减去输出预留、安全余量和序列化工具定义占用。`TokenEstimator` 初期采用保守的序列化字符估算，未来可接入模型专用 tokenizer 或服务商返回的 usage 数据。

旧的 `model.max_tokens` 只作为输出 token 配置别名读取，不再用作上下文窗口。

### 6. 持久化协议完整消息并迁移旧会话

持久化 transcript 中的每条消息都具有稳定 ID，并保存 role、content、tool calls、tool-call ID 和 timestamp。加载旧版 role/content/timestamp 会话时，按文件顺序分配稳定 ID，缺失的工具元数据保持为空。旧文件无需立即重写，在下一次成功保存时自动迁移。保存过程先写临时文件，再执行替换，避免不完整写入破坏旧会话。

## Risks / Trade-offs（风险与权衡）

- **结构化摘要仍可能遗漏细节** → 保留权威 transcript，记录 checkpoint 覆盖范围，并增加针对性校验和回归测试。
- **保守 token 估算可能过早触发压缩** → 通过接口隔离估算逻辑，并在可用时记录服务商实际 usage。
- **Transcript 文件会持续增长** → 当前优先保证正确性；保留和归档策略另行设计。
- **旧会话已经缺失的工具元数据无法恢复** → 只迁移实际存在的数据，不虚构不可获得的字段。
- **状态拆分增加编排复杂度** → 明确分离 transcript、checkpoint、assembler 和 summarizer 的职责，并分别测试。

## Migration Plan（迁移计划）

1. 新增上下文配置默认值，同时兼容旧输出 token 配置。
2. 引入持久化 transcript/checkpoint 模型和旧会话兼容加载。
3. 在不启用破坏性压缩的前提下加入 turn 分组、token 估算和上下文装配。
4. 用候选 checkpoint 生成及校验替换原地压缩。
5. 将模型调用切换到临时装配的请求上下文，并验证完整 transcript 始终不变。
6. 回归测试通过后，删除或弃用旧的破坏性压缩路径。

回滚时可以禁用上下文装配中的 checkpoint，但继续保留新的 transcript 格式和旧会话兼容加载能力。

## Open Questions（待确认问题）

- 需要为每个配置模型确认权威的上下文窗口大小；确认前使用可配置的保守默认值。
- 需要根据实际监控结果决定多久从原始 transcript 完整重建一次 checkpoint，以限制摘要漂移。
