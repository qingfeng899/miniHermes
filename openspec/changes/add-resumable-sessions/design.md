## Context

参见 [proposal.md](proposal.md) 的动机。当前 `Agent` 构造器立即生成随机 session ID，CLI 只能创建新 Agent。`SessionManager.getSession` 同时承担“加载”和“缺失时创建”两种语义，并在读取异常时返回空会话，因此生产调用链无法可靠地区分新建、恢复失败和恢复成功。

已有 `Session` JSON 已经保存协议完整 transcript 和 `ContextCheckpoint`，`ContextManager.setCheckpoint` 也能够接受恢复状态。本设计复用这些能力，不改变压缩算法或持久化格式。

## Goals / Non-Goals

**Goals:**

- 让新的核心 Agent 创建入口在初始化时确定 session ID。
- 让 CLI 能够显式选择新建或恢复会话。
- 确保 transcript、工具协议元数据和 checkpoint 在第一条新消息前恢复。
- 让缺失、损坏和不一致状态产生可观察、不可覆盖原文件的结果。
- 保持现有 JSON 会话文件兼容，并通过端到端测试证明跨进程恢复有效。

**Non-Goals:**

- 不把 JSON 存储迁移到 SQLite，也不增加会话列表或全文搜索。
- 不修改 checkpoint schema、压缩阈值、摘要 prompt 或 token 估算策略。
- 不恢复进程中断时尚未形成最终 assistant 响应的半完成 turn。
- 不支持两个进程同时写入同一个 session；本阶段仅保证单进程内的会话所有权。
- 不修改或删除非 CLI 平台集成；其会话身份策略另案处理。

## Decisions

### 1. 使用显式打开模式代替可变 session ID

新增会话打开抽象，只表达 `NEW` 和 `RESUME` 两种模式。核心调用入口把目标 session ID 和打开模式传入 Agent 创建流程。保留现有构造器和 `setSessionId` 以维持向后兼容，本变更不迁移其他调用方。

选择显式模式，是因为单一 `getSession(id)` 会把“用户要求恢复但拼错 ID”解释成新建，可能随后覆盖同名损坏文件。替代方案是用布尔参数 `createIfMissing`，但它在调用点不够直观，也更容易传错。

### 2. SessionManager 分离查找、创建和打开语义

为持久化层提供不产生副作用的查找/存在性检查，以及严格的新建和恢复操作。恢复时的缺失和反序列化失败向上返回明确异常；只有 `NEW` 可以创建空会话。读取失败绝不放入 `activeSessions`，也不允许后续保存覆盖原文件。

继续复用临时文件加原子替换的保存策略。与引入新的 repository 框架相比，这一改动更小，也足以修复当前生命周期语义；repository/SQLite 抽象留给后续存储变更统一设计。

### 3. Agent 初始化采用“确定身份—加载状态—初始化附属组件”的顺序

Agent 创建流程按以下顺序执行：

1. 解析并校验 session ID 与打开模式。
2. 通过 SessionManager 新建或加载 Session。
3. 将持久化的非 system 消息复制到 `conversationHistory`，在开头注入当前版本的 system prompt。
4. 校验并恢复 checkpoint；若 checkpoint 无效，则记录警告并使用完整 transcript，不修改磁盘状态。
5. 使用最终 session ID 初始化轨迹收集、知识提取等附属组件。
6. 此后才允许 `run` 或 `processUserMessage` 接受输入。

恢复时替换而不是复用持久化 system 消息，可以避免配置或工具变化后继续使用过期 system prompt，同时不改变用户、assistant 和 tool 消息的稳定 ID。替代方案是在第一次 `processUserMessage` 时延迟恢复，但它会让 Agent 在部分初始化状态下可见，也更容易遗漏非 CLI 入口。

### 4. CLI 使用显式 `--resume <session-id>`

`chat-commend` 默认创建新会话并打印 session ID；指定 `--resume <session-id>` 时只恢复已有会话，缺失或损坏均以非零退出码结束，不自动创建同名会话。后续如果需要用户指定新 ID，可以独立增加 `--new-session-id`，本阶段不让一个参数同时承担新建和恢复语义。

该设计比自动恢复“最后一次会话”更可预测，也不会在共享终端上意外打开他人的上下文。

### 5. 恢复时验证 checkpoint 边界，失败时回到完整 transcript

加载 checkpoint 后至少验证 schema 版本、`coveredThroughMessageId` 是否存在，以及覆盖边界是否落在完整 turn 末尾。验证失败时将内存 checkpoint 设为空，并让 `ContextManager` 从完整 transcript 重新装配/压缩。不得采用“保留无效 checkpoint 再删除旧 turn”的降级方式，否则会制造模型不可见的语义空洞。

本阶段不重新计算历史 source digest，因为现有 checkpoint 的 digest 只覆盖当次新增摘要源，无法仅凭最终 transcript 高效重建所有迭代输入。更强的 checkpoint 证据链属于后续 schema 变更。

### 6. 以完整 turn 为持久化提交点

当模型产生最终、不含 tool calls 的 assistant 响应时，先将其加入 transcript，再把 transcript 与当前 checkpoint 一次写入 Session。工具循环中间结果只保留在内存，直至形成完整 turn；异常退出最多丢失当前半完成 turn，但不会把孤立 tool 消息提交为新的有效恢复点。

保留当前 JSON 原子替换策略，而不是每条消息都写盘，可维持工具调用链一致性并减少写放大。模型预算错误和最大工具轮次等受控终止路径仍保存最后一个协议完整边界；若当前 transcript 处于不完整工具链，则只保存此前完整前缀。

## Risks / Trade-offs

- [持久化 system prompt 与当前配置不同] → 恢复时只保留非 system 权威消息，并注入当前 system prompt。
- [损坏 checkpoint 导致重新压缩成本] → 安全回退到完整 transcript，并记录结构化警告；不牺牲语义正确性。
- [同一 session 被多进程同时打开可能最后写入者覆盖] → 本阶段明确限制单进程所有权；未来 SQLite 迁移时增加锁或乐观版本控制。
- [完整 turn 才落盘会丢失当前长工具任务] → 接受最多丢失未完成 turn，换取协议完整性；后续可单独设计带状态的进行中 turn 日志。
- [兼容入口仍允许后置修改 session ID] → 新建和恢复保证仅适用于新的核心创建入口；后续 breaking change 再收紧旧 API。

## Migration Plan

1. 先增加 SessionManager 的严格新建/恢复 API 和恢复异常，不改变现有 `getSession` 调用。
2. 增加 Agent 新建/恢复工厂和初始化恢复逻辑，并保留原构造器及平台兼容入口。
3. 增加 CLI `--resume` 与 session ID 输出。
4. 通过现有 JSON、legacy JSON、压缩 checkpoint 和工具调用会话的跨实例测试验证兼容性。

回滚时可恢复 CLI 的旧 Agent 创建方式；会话 JSON schema 未变化，新版本写入的文件仍能由旧代码读取。非 CLI 平台入口未被修改，不需要迁移或回滚。
