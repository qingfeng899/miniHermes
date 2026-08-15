## 1. 明确会话存储语义

- [x] 1.1 增加 `NEW`、`RESUME` 会话打开模式，以及可区分不存在、冲突和读取失败的受控异常
- [x] 1.2 重构 `SessionManager`，提供无副作用查找、严格新建和严格恢复 API，并阻止读取失败后用空会话覆盖原文件
- [x] 1.3 为缺失会话、重复新建、损坏 JSON、legacy JSON 和原子写入失败增加 `SessionManager` 回归测试

## 2. 接入 Agent 恢复生命周期

- [x] 2.1 增加 Agent 新建/恢复工厂或等价创建入口，使核心调用链在初始化时确定 session ID，同时保留现有构造器和平台兼容入口
- [x] 2.2 在 Agent 接收输入前恢复持久化 transcript，去除旧 system 消息、注入当前 system prompt，并保持非 system 消息 ID、顺序和工具调用元数据不变
- [x] 2.3 校验恢复 checkpoint 的 schema、covered-through 消息和完整 turn 边界；无效时清空内存 checkpoint、保留完整 transcript 并记录可诊断日志
- [x] 2.4 调整轨迹收集和知识提取初始化顺序，确保所有附属组件只使用最终 session ID 且恢复过程不会重复初始化临时会话
- [x] 2.5 将持久化提交限制在完整 turn 边界，覆盖最终 assistant 响应、完整工具循环、预算错误和最大工具轮次等终止路径
- [x] 2.6 增加经由生产 Agent 创建入口执行的跨实例恢复集成测试，验证普通会话、压缩 checkpoint、工具调用链和无效 checkpoint 降级

## 3. 暴露 CLI 恢复入口

- [x] 3.1 为 `chat-commend` 增加 `--resume <session-id>`，默认新建会话时打印 session ID，严格恢复失败时返回非零退出码且不创建文件
- [x] 3.2 增加 CLI 参数与启动行为测试，覆盖默认新建、成功恢复、会话不存在和会话损坏场景

## 4. 兼容性与验证

- [x] 4.1 更新会话管理文档，说明 CLI 新建、`--resume`、损坏状态处理方式和本变更的 CLI 范围
- [x] 4.2 运行 `mvn test`，确认上下文压缩、Session JSON 兼容和新增恢复测试全部通过
- [x] 4.3 运行 `mvn clean package`，并使用打包后的 CLI 手动验证新建后按显示的 session ID 恢复对话
