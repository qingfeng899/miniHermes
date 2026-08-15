# 00 - sk-hermes 面试材料导航

`interview/` 只保存面试问题、回答框架、设计权衡、代码定位和可能追问。项目实现教学请从 [文档中心](../index.html) 和 `guide/` 开始阅读。

## 推荐顺序

1. [项目面试亮点](./01-project-highlights.md)
2. [简历技术亮点](./02-resume-highlights.md)
3. [MCP 长连接生命周期](./03-mcp-lifecycle.md)
4. [长期记忆系统](./04-long-term-memory.md)
5. [有界记忆与显式整理](./05-memory-capacity-and-consolidation.md)
6. [Memory 与 Skill 的设计边界](./06-memory-vs-skill.md)
7. [Skill 安全风险与防护](./07-skill-security.md)
8. [压缩后的历史消息如何处理](./08-context-history-after-compression.md)
9. [模拟面试复盘与改进建议](./09-mock-interview-review.md)
10. [sk-hermes 简历写作稿](./10-hermes-resume-writing.md)
11. [项目最难的地方：长对话上下文管理](./11-hardest-part-context-management.md)
12. [SQLite 会话恢复与全文检索](./12-sqlite-session-search.md)
13. [Checkpoint v2 摘要质量门禁](./13-checkpoint-quality.md)
14. [受控自进化：候选、审核与晋升](./14-controlled-evolution.md)
15. [项目模拟面试题及推荐回答](./项目模拟面试题及推荐回答.md)

## 使用方式

每个主题建议先准备三个版本：

- 30 秒：一句话说明问题、核心方案和结果；
- 2 分钟：补充架构、关键类和设计权衡；
- 深入追问：说明失败处理、边界条件、限制及未来优化。

## 内容状态

- `01`、`02`、`04`、`08`、`10`、`11` 已按当前实现更新：SQLite 会话存储、`session_search`、Checkpoint v2 和待审核学习候选。
- `12`～`14` 是本轮新增的重点面试主题，建议优先准备。
- 当前自动学习不会直接写入长期记忆或创建 Skill，只登记带来源证据的 `PENDING` 候选。
- 新 Session 写入 SQLite；旧 JSON 只作为幂等迁移源并保留原文件。
- 飞书代码仍存在，但不再作为当前简历和面试主线。
- Skill 和 Feishu 的完整实现说明已经移动到 `guide/`。
- 旧两级上下文压缩和 MCPTool 重构记录已经移动到 `history/`。
