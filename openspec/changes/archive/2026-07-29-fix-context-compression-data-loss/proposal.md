## Why（变更原因）

当前上下文压缩会直接替换内存中的完整会话，并在持久化时覆盖原始记录；第一层压缩还会丢弃滑动窗口中的 assistant/tool 消息，摘要器则会原地修改消息角色和内容。这会造成对话消失、工具调用链断裂、协议消息失真，并使后续会话无法恢复，因此需要把完整会话记录与发送给模型的工作上下文分离。

## What Changes（变更内容）

- 引入追加式完整会话记录，压缩不得删除或改写原始消息。
- 建立独立的上下文装配流程，由系统提示、结构化摘要、相关历史和最近完整对话轮次组成模型请求。
- 以完整 turn/tool-call bundle 为压缩边界，禁止拆分 assistant tool call 与对应 tool result。
- 将摘要处理改为无副作用操作，并为摘要维护覆盖范围、版本和 token 元数据。
- 分离模型上下文窗口、最大输出 token、压缩触发水位和安全余量配置。
- 对压缩执行候选生成、完整性校验和原子应用；失败时保留原上下文并安全降级。
- 持久化完整 transcript 与派生 checkpoint，避免压缩结果覆盖原始会话。
- 增加对消息保留、工具链完整性、重复压缩、失败回退和会话恢复的自动化测试。

## Capabilities（能力范围）

### New Capabilities（新增能力）

- `context-management`：定义不可变会话记录、预算驱动的上下文装配、结构化摘要、安全压缩、工具调用边界和持久化恢复行为。

### Modified Capabilities（修改能力）

无。

## Impact（影响范围）

主要影响 `Agent`、`ContextCompressor`、`ChatSummarizer`、`CompressionService`、`Session`、`SessionManager` 和 `HermesConfig`，并新增对应的上下文压缩与持久化测试。模型请求协议保持 OpenAI-compatible，但配置将明确区分输入上下文容量与输出限制；旧配置缺失新字段时需要提供安全默认值和兼容读取逻辑。
