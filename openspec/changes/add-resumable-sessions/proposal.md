## Why

Hermes 当前会把 transcript 和 context checkpoint 写入磁盘，但生产 Agent 每次启动都会生成新的 session ID，也不会把已保存状态恢复到 `conversationHistory` 和 `ContextManager`。这使 CLI 中的持久化会话无法真正继续使用，表现为“记录存在但上下文丢失”。

## What Changes

- 提供显式的新建与恢复会话入口，使 CLI 用户能够按 session ID 继续已有会话。
- Agent 在处理新的用户消息之前加载并恢复完整 transcript 和最新 checkpoint。
- CLI 支持以 session ID 继续已有会话，并在会话不存在时给出明确、可控的结果。
- 每个完成的对话 turn 都持久化恢复所需状态，保证进程异常退出后最多丢失当前未完成 turn。
- 增加覆盖 CLI、checkpoint、工具调用链和跨进程恢复的集成测试。
- 本变更不修改非 CLI 平台集成，也不引入 SQLite、全文搜索、工具输出裁剪或新的摘要质量策略；这些作为后续独立变更处理。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

- `context-management`: 将已有的会话持久化与恢复要求接入生产 Agent 与 CLI 生命周期，要求首条新消息前恢复 transcript、checkpoint 和工具调用关系。

## Impact

- 主要影响 `Agent` 的创建/初始化 API 和 CLI 子命令。
- `SessionManager` 与 `Session` 继续使用现有 JSON 存储格式，但需要提供“仅恢复已有会话”和明确区分新建/恢复的语义。
- `ContextManager` 的 checkpoint 恢复能力将接入生产调用链，不改变现有压缩算法。
- 非 CLI 平台代码保持现状；本变更保留现有兼容入口。
- 不增加新的外部运行时依赖，也不包含持久化格式的大规模迁移。
