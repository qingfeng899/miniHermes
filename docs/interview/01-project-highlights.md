# 01 - sk-hermes 项目面试亮点

---

## 一、Agent 对话引擎

### 做了什么

从零实现了一个 LLM Agent 的多轮对话闭环：

```
用户输入 → 请求模型 → 返回 tool_calls → 执行工具 → 回填结果 → 再次请求 → 最终回复
```

这不是简单的"调 API 返回结果"，而是**模型-工具-模型**的循环：模型说要调什么工具，Agent 解析参数、真正去执行、把结果塞回对话历史、再让模型继续思考。直到模型觉得任务完成、不再要求调工具为止。

### 面试怎么说

> "我实现了一个完整的 Agent 执行引擎。它的核心是一个 while 循环：每次拿到模型响应后，检查有没有 tool_calls，有就解析参数、分发到工具注册表执行、把结果回填到对话历史，然后继续请求模型。循环终止条件是模型返回纯文本回复或超过最大轮次。整个过程遵循 OpenAI function calling 协议。"

### 对应代码

`agent/Agent.java` — `processUserMessage()`，约 40 行

---

## 二、受控学习候选系统

### 做了什么

Agent 会在会话结束后分析对话，但模型生成的内容不会直接改变长期记忆或技能：

```
会话结束
    ↓
① LLM 分析对话 → 提取 3-5 条关键洞察
    ↓
② 规则粗筛 → 判断哪些值得进入候选队列
    ↓
③ 检查是否达到技能提取门槛（工具调用≥3, 用户消息≥2, 总消息≥6）
    ↓
④ 记忆/技能提案写入 learning_candidates，状态=PENDING
```

**三层产物**：
| 产物 | 用途 | 例子 |
|------|------|------|
| 洞察 | 本次对话的摘要 | "用户偏好使用 Maven 构建" |
| 记忆候选 | 尚未生效的跨会话事实提案 | "该项目的 Java 版本是 21" |
| 技能候选 | 尚未晋升的工作流提案 | "创建 Spring Boot 项目的标准步骤" |

候选保存来源 session、证据 message IDs、指纹和出现次数。相同候选重复出现时累加 occurrence，而不是生成多份文本。只有显式 `memory_save` 或未来的审核晋升流程才会改变运行时知识。

### 面试怎么说

> "我没有让模型生成的经验直接修改 Agent。KnowledgeExtractor 只负责提出记忆或技能候选，LearningCandidateManager 将候选以 PENDING 状态写入 SQLite，并记录来源会话和证据消息；相同候选通过 SHA-256 指纹幂等聚合。生成者不能同时充当审批者，因此当前没有自动批准路径。"

### 对应代码

`extract/KnowledgeExtractor.java` + `manager/LearningCandidateManager.java` + `bean/LearningCandidate.java`

---

## 三、MCP 工具网关

### 做了什么

MCP（Model Context Protocol）是 Anthropic 发布的开放协议，让 LLM 能调用外部工具。我实现了 MCP 客户端，Agent 可以**动态接入任何兼容 MCP 协议的远程工具服务器**。

```
Agent 调工具
    ↓
MCPTool.callTool("browser", "navigate", {url: "https://example.com"})
    ↓
HTTP 请求 → MCP Server（如浏览器服务、文件系统服务）
    ↓
返回结果 → 回填对话历史
```

**关键设计**：
- McpSyncClient 按 server 名缓存，同一 server 共享一个 SSE 长连接——比如浏览器工具需要保持会话状态
- 支持环境变量自动发现（`MCP_SERVER_1_NAME=xxx`、`MCP_SERVER_1_URL=xxx`）+ 运行时 `mcp_add_server` 动态添加
- 对外暴露 5 个工具：列出服务器、列出工具、调用工具、添加服务器、关闭连接

### 面试怎么说

> "我基于 MCP 协议实现了一个工具网关。Agent 通过它可以调用任何兼容 MCP 标准的远程工具服务器。我做了连接池管理——同一个 server 复用一条 SSE 长连接，保证浏览器等有状态工具上下文不丢失。除了启动时从环境变量加载，LLM 也能在运行时通过 mcp_add_server 工具动态注册新的 MCP 服务器。"

### 对应代码

`tool/MCPTool.java`（258 行）

---

## 四、技能管理系统

### 做了什么

技能是比记忆更"重"的知识形态——它不是一句话偏好，而是一整套可复用的操作流程（比如"创建 Spring Boot 项目的标准步骤"）。我实现了一个完整的技能管理系统，让 LLM 能自主创建、搜索、更新、删除技能。

```
技能来源
├── 受控候选：KnowledgeExtractor 只登记 PENDING 提案，不直接安装
├── 显式创建：对话中 Agent 主动调用 skill_manage 工具保存
└── 远程仓库：SkillHubClient 从远端拉取社区技能

技能加载
├── 内置技能：skills/ 目录（项目自带）
├── 用户技能：~/.skhermes/skills/ 目录（优先级高于内置）
└── 按需通过 skill_list / skill_search / skill_get 发现和读取
```

**技能文件格式**（SKILL.md）：
```markdown
---
name: spring-boot-init
description: 创建 Spring Boot 项目的标准流程
version: 3
tags: [java, spring, maven]
usage_count: 12
---
   步骤
1. 使用 maven-archetype 生成项目骨架
2. 配置 application.yml
...
```

**关键设计**：
- **版本管理**：每次更新 version++，metadata 记录 `last_patch_reason` 和 `last_patch_time` 用于审计
- **优先级覆盖**：用户技能目录中的同名技能覆盖内置版本，允许个性化定制
- **使用统计**：`recordUsage()` 追踪技能被调用的次数和时间
- **显式维护**：Agent 可通过 `skill_manage` 创建或 patch 技能，但这属于工具调用，不是会话结束后的自动晋升

### 面试怎么说

> "我实现了一个技能管理系统。技能是比记忆更复杂的知识形态——它是一整套可复用的操作流程。技能以 SKILL.md 文件存储，YAML frontmatter 记录元数据，正文是执行指令。Agent 可以在明确的工具调用中创建或修补技能；会话结束后的 KnowledgeExtractor 只生成 PENDING 候选，不会自动安装。技能内容按需通过 list、search 和 get 获取，避免把全部技能正文塞进 system prompt。"

### 对应代码

`manager/SkillManager.java`（428 行） + `tool/SkillTool.java` + `tool/RemoteSkillTool.java` + `http/SkillHubClient.java`

---

## 五、可选平台适配（非当前面试主线）：飞书

### 做了什么

仓库仍保留飞书适配器，但当前架构评估、简历和面试不以它为主线。只有面试官追问多入口适配时，再用它说明平台 I/O 与 Agent 核心解耦。

```
飞书用户发消息
    ↓
WebSocket 长连接收到事件（Lark SDK）
    ↓
FeishuAgent.handleMessage()
    ↓ 解析 sender openId + 文本内容
    ↓
Agent.processUserMessage(msg)  ← 同一个大脑
    ↓ 返回 String
    ↓
FeiShuClient.sendTextMsg()  → 飞书 HTTP API 回复
```

**架构变化**：改造前 Agent 的思考逻辑和 `System.out.println` 打印混在一起，没法复用。改造后 `processUserMessage` 只返回 String，CLI 和飞书各自决定怎么展示。

**关键设计**：
- **多用户隔离**：`ConcurrentHashMap<openId, Agent>`，每个飞书用户一个独立 Agent，对话历史互不干扰
- **异步线程池**：WebSocket 事件回调不能长时间阻塞（会断开连接），消息处理丢给 `ExecutorService` 异步执行
- **连接复用**：FeiShuClient 构造时创建 Lark Client 实例，复用长连接

### 面试怎么说

> "我让 Agent 接入了飞书，用户可以直接在飞书上跟 Agent 对话。为了不阻塞 WebSocket 心跳，消息处理用线程池异步执行。不同用户通过 ConcurrentHashMap 隔离各自的 Agent 实例和对话历史。飞书的发送端也做了连接复用，避免每次发消息都重新建连。"

### 对应代码

`feishu/FeishuAgent.java`（121 行） + `feishu/FeiShuClient.java`（86 行）

---

## 六、上下文压缩

### 做了什么

LLM 的 context window 有限，但压缩不能破坏完整历史。我把数据分成两层：

```
完整 transcript（只追加、可恢复）
    ↓ 每次请求前
ContextManager.assemble()
    ├─ TurnGrouper：保护完整工具调用链
    ├─ TokenEstimator：计算真实输入预算
    ├─ 超阈值时生成结构化 checkpoint 候选
    ├─ 校验覆盖 ID、source digest、源消息和硬预算
    └─ 临时装配 system + checkpoint + recent + active
            ↓
        ModelClient
```

摘要失败时不清空历史，也不覆盖旧 checkpoint，只在本次请求中省略最早的 completed turn；active turn 和工具调用 bundle 始终保留。

### 面试怎么说

> "我没有直接截断或覆盖对话历史，而是把 canonical transcript 和模型请求上下文分离。旧 completed turns 可以进入结构化 checkpoint，最近 turn 和活动工具链逐字保留；checkpoint 先生成候选，再校验覆盖边界、源摘要和最终预算，失败时非破坏性降级。"

### 对应代码

`compress/ContextManager.java` + `compress/TurnGrouper.java` + `compress/CheckpointSummarizer.java` + `compress/CompressionService.java`

---

   简历一句话版本

> **sk-hermes 可恢复 LLM Agent Runtime** | Java 21 | 个人项目
> - 从零实现多轮对话 Agent 引擎（LLM + 工具调用闭环），支持 OpenAI function calling 协议
> - 设计受控学习候选系统：自动提取结果只进入带来源证据的 PENDING 队列，通过指纹去重和 occurrence 聚合避免低质量知识直接生效
> - 实现 MCP 协议网关，Agent 可动态接入任何兼容 MCP 标准的远程工具服务器
> - 实现技能管理系统：YAML 格式存储、版本控制、优先级覆盖、LLM 自主创建和更新技能
> - 实现非破坏性上下文压缩：结构化 checkpoint + turn 原子边界 + 失败安全降级，完整 transcript 可恢复
> - 使用 SQLite 事务同时提交 Session 聚合、消息投影和 FTS5 索引，支持严格恢复、旧 JSON 无损迁移和中文历史搜索
