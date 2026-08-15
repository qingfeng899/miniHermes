# 09 - 模拟面试复盘与改进建议

> 最近维护：2026-08-14  
> 适用项目：sk-hermes、智能 OnCall 系统

## 一、总体评价

这次面试给人的整体感觉是：

> **项目内容有亮点，但表达缺乏结构、部分技术点掌握不够深入，而且简历描述与当前代码实现存在不一致，导致项目含金量没有充分表现出来。**

如果按照 Java Agent 初级或校招岗位进行评估：

| 维度 | 评价 | 主要原因 |
|---|---:|---|
| 项目选题 | 8/10 | 涵盖 Agent、RAG、MCP、上下文、记忆、Skill 和 Multi-Agent |
| 工程实践 | 7/10 | 实现了协议解析、工具注册、持久化、连接复用等具体能力 |
| 技术掌握 | 5/10 | 知道大致流程，但很多“为什么、如何保证”没有讲清楚 |
| 表达能力 | 3/10 | 大量使用“呃、就是、然后”，答案缺乏结构 |
| 简历一致性 | 4/10 | 上下文压缩描述仍停留在已废弃的旧实现 |
| 项目可信度 | 5/10 | 部分回答容易让面试官认为只是调用框架 API |

当前最需要解决的不是继续增加新功能，而是：

1. 统一简历、当前代码和面试回答；
2. 梳理项目核心调用链；
3. 回答时使用固定结构；
4. 准备设计原因、失败场景和方案权衡。

---

## 二、做得比较好的地方

### 1. 两个项目可以形成良好对照

#### sk-hermes

- 不依赖 Spring AI；
- 自己实现模型 HTTP 请求；
- 自己解析 tool calls；
- 自己实现 Agent 工具循环；
- 自己管理上下文、Session、长期记忆、Skill 和 MCP。

它可以用来证明对 Agent 底层运行机制的理解。

#### 智能 OnCall

- 使用 Spring AI Alibaba；
- 偏向业务系统落地；
- 包含 Agentic RAG；
- 包含 Plan-Execute-Replan；
- 包含 Multi-Agent；
- 使用 SSE 流式输出。

它可以用来证明使用框架快速解决业务问题的能力。

推荐面试表达：

> 第一个项目帮助我理解 Agent 底层机制，第二个项目帮助我理解如何利用成熟框架快速搭建实际业务系统。

### 2. MCP 长连接复用是有价值的工程点

项目按照 server 名缓存 MCP Client，复用长连接，以保证浏览器等有状态 MCP Server 的上下文连续。

需要继续准备以下追问：

- 为什么不能每次创建新连接？
- Client 缓存如何保证线程安全？
- MCP Server 失效后如何重连？
- 连接在什么时候关闭？
- 多用户之间如何隔离浏览器状态？
- 同一个 MCP Server 是否允许并发调用？

### 3. Skill、模型和工具的职责基本理解正确

正确的职责边界是：

```text
Agent
├─ 加载和筛选 Skill
├─ 把 Skill 注入模型上下文
├─ 注册工具
└─ 执行模型返回的工具调用

模型
├─ 理解 Skill
├─ 规划执行步骤
└─ 决定何时调用哪个工具

工具
└─ 真正执行文件、浏览器、网络和 MCP 操作
```

Skill 是供模型阅读的流程说明，不等于工具本身。

---

## 三、最严重的问题：上下文压缩讲错了

面试中描述的是旧实现：

```text
消息打分
→ 按分数选择部分消息
→ 清空 conversationHistory
→ 写回摘要结果
→ 压缩结果覆盖原始历史
```

并且明确回答：

> 压缩完成后，旧聊天记录会消失，只能看到压缩后的内容。

面试官立即发现了这个问题。这个回答会使面试官认为系统存在严重的数据丢失风险。

但当前 sk-hermes 已经改为非破坏性 checkpoint 架构：

```text
完整 transcript 始终保留
        ↓
每次请求前复制临时消息快照
        ↓
按照完整 Turn 分组
        ↓
较旧 completed Turns 生成结构化 checkpoint
        ↓
system + checkpoint + recent Turns + active Turn
        ↓
发送给模型
```

### 简历需要删除的描述

> 两级上下文压缩：Level 1 规则摘要，零 token 成本；Level 2 LLM 语义压缩兜底。

### 推荐替换为

> **非破坏性上下文管理：将完整 transcript 与模型请求上下文分离，按 Turn 原子保护 tool call/result 协议边界；较旧 completed Turns 生成结构化 checkpoint，支持候选校验、失败安全降级和 Session 持久化。**

### 面试回答模板

> 我的上下文管理不是直接删除历史，而是将完整 transcript 和模型请求上下文分开。Agent 始终以追加方式保存完整 user、assistant 和 tool 消息。每次请求模型前，ContextManager 会复制 transcript，按照完整 Turn 分组，并计算输入预算。超过阈值后，只把较旧、已完成且协议合法的 Turn 交给模型生成结构化 checkpoint，最近 Turn 和当前活动工具链仍然逐字保留。checkpoint 校验通过后会追加到 system message，再与 checkpoint 之后的原始消息一起发送给模型。摘要失败也不会覆盖原历史，只会在本次临时请求中整组省略最早的 completed Turn。

如果面试官追问持久化：

> Session 会分别保存完整 transcript 和 checkpoint。模型请求中的压缩视图只是临时数据，不会覆盖完整历史，因此磁盘中仍可保留完整协议消息。

---

## 四、Spring AI Alibaba 的回答过于薄弱

面试官询问：

- Spring AI Alibaba 是做什么的？
- 它和 Spring AI 有什么区别？
- 为什么选择它？

回答“文档比较简单、比较好上手”不能构成有效的技术选型理由，会使面试官认为只是跟随教程调用 API。

### 建议理解

可以从两个层次区分：

```text
Spring AI
├─ 模型调用抽象
├─ ChatClient
├─ Tool Calling
├─ VectorStore
├─ Advisor
└─ MCP 等基础能力

Spring AI Alibaba
├─ 基于 Spring AI 的基础抽象
├─ 阿里模型生态集成
├─ Agent Framework
├─ Graph Runtime
├─ 工作流编排
└─ Multi-Agent 模式
```

### 推荐回答

> Spring AI 更偏底层通用抽象，统一不同模型提供商的 ChatModel、EmbeddingModel、VectorStore、Tool Calling、Advisor 和 MCP 接口。Spring AI Alibaba 在这些能力之上增加了阿里模型生态集成，以及 Agent Framework 和 Graph Runtime，更适合实现有状态工作流和 Multi-Agent 编排。我的 OnCall 项目需要 Plan-Execute-Replan 和多 Agent 工作流，因此选择了 Spring AI Alibaba；如果只是简单聊天或普通 RAG，Spring AI 本身也可以完成。

回答重点应该是：

```text
项目需求
→ 需要 Graph 和 Multi-Agent 编排
→ 因此选择 Spring AI Alibaba
```

而不是：

```text
文档简单
→ 因此选择
```

---

## 五、Multi-Agent 调用链没有讲清楚

面试中对 Supervisor、Planner、Executor 的关系多次修改：

- 有时说 Planner 决定是否 replan；
- 有时说 Supervisor 决定；
- 有时说 Executor 直接返回 Planner；
- 后来又改成先返回 Supervisor。

这会让面试官怀疑没有真正理解编排状态。

需要根据实际代码确认唯一正确的数据流。推荐表达：

```text
用户告警
    ↓
Supervisor
    ↓ 没有计划
Planner：生成排查计划
    ↓
Supervisor
    ↓ 存在待执行步骤
Executor：执行当前步骤，调用日志、监控、知识库工具
    ↓
Supervisor：检查执行结果
    ├─ 已解决 → 输出根因和修复建议
    ├─ 还有待执行步骤 → 继续 Executor
    └─ 结果偏离或信息不足 → 调用 Planner 重新规划
```

### Supervisor

- 读取共享状态；
- 决定下一步调用 Planner 还是 Executor；
- 判断是否结束；
- 控制最大迭代次数；
- 防止流程无限循环。

### Planner

- 根据问题和已有证据生成计划；
- 维护待执行步骤；
- 执行失败或证据变化时重新规划；
- 不直接执行日志查询等工具。

### Executor

- 执行计划中的当前步骤；
- 调用日志、监控、知识库等工具；
- 把 observation 写回共享状态；
- 不负责决定整个流程是否终止。

建议准备共享状态的数据结构：

```text
question
plan
currentStep
observations
evidence
rootCause
retryCount
status
```

面试官真正想了解的是：

> 状态如何流转、谁负责决策、谁负责执行、什么时候终止、如何防止死循环。

---

## 六、受控学习系统讲得过于抽象

面试中将最难点描述为：

> 设计理念，哪些适合长期记忆，哪些适合 Skill。

方向正确，但缺少具体工程问题。

### 推荐回答

> 受控学习系统最难的不是调用一次 LLM，而是控制知识晋升质量。如果将所有对话直接写入长期记忆，会产生大量低价值或错误信息；如果任意工具调用流程都直接生成 Skill，也会产生重复、不可执行的 Skill。因此我把“候选生成”和“正式晋升”拆成两个阶段。
>
> 第一阶段只生成候选：从成功执行的 turn 中提取可复用知识，同时保存来源、证据片段、指纹和出现次数。自动流程只允许写入 `PENDING` 候选区，不能直接修改正式 Memory。
>
> 第二阶段负责晋升：候选必须经过人工审核或独立评测，才能进入正式 Memory；Skill 还需要验证工具引用、成功率、适用条件和可回滚版本。这样可以把“模型负责提出建议”和“确定性程序负责证据、状态及安全边界”分开。

### 建议准备的失败场景

- 模型提取出错误事实怎么办？
- 相同记忆重复写入怎么办？
- 用户临时要求是否应该长期保存？
- 恶意对话能否污染长期记忆？
- Skill 引用了不存在的工具怎么办？
- Skill 中包含脚本时是否允许直接执行？
- 远程 Skill 如何防止路径穿越？

---

## 七、参考开源项目的表达方式需要改进

面试中直接说：

> 自进化系统是仿 Hermes 的。

诚实没有问题，但“仿”会削弱项目所有权。

推荐表达：

> 设计思路参考了开源 Hermes 的持续学习与上下文管理理念，但没有直接复用其 Agent 框架代码。我的 Java 实现重新设计了 SQLite 会话存储、消息全文检索、Checkpoint v2 质量门禁、带证据的 PENDING 学习候选和 MCP 工具集成。参考的是理念，数据模型、执行流程和工程边界均结合本项目重新实现。

需要提前准备三个问题：

1. 参考项目原来如何实现？
2. 自己做了哪些修改？
3. 为什么要进行这些修改？

---

## 八、SDD 回答缺少质量保证

OpenSpec 流程讲得基本正确：

```text
proposal
→ design
→ specs
→ tasks
→ apply
→ verify
→ archive
```

但在“如何判断模型实现正确”这个问题上，只回答：

> 模型会写测试，我再启动项目体验一下。

模型自己生成实现再自己生成测试，可能出现错误实现和错误测试相互匹配。

### 推荐回答

> SDD 的价值不是让模型自动写代码，而是先固定需求、设计和验收条件。实现完成后，我会分三层验证：第一，规格验证，逐条检查 tasks 和 acceptance criteria；第二，自动验证，运行单元测试、集成测试和完整 Maven 构建；第三，人工验证，检查关键代码路径、异常分支和实际 CLI 行为。如果实现结果和需求不一致，我会优先修改 specification 或 design，保证规格仍然是权威来源，再让模型基于更新后的规格继续修改，而不是直接反复改代码。

需要关注：

- 正常路径与异常路径是否都有测试；
- 是否增加回归测试；
- 是否人工检查 `git diff`；
- 是否验证配置兼容；
- 是否审查模型生成的断言；
- 是否检查安全边界。

---

## 九、表达问题

面试中大量出现：

```text
呃
就是
这种
然后然后
那个那个
我记得
应该
可能
直接调用 API
```

容易产生以下负面印象：

1. 对项目不够熟悉；
2. 没有形成自己的技术总结；
3. 项目可能不是独立完成的。

### 推荐回答结构

```text
结论
→ 核心流程
→ 为什么这样设计
→ 异常情况和方案权衡
```

例如回答上下文压缩：

> 先说结论，我采用的是非破坏性上下文压缩，不会删除原始历史。流程分四步：第一，复制完整 transcript；第二，按 Turn 保护工具调用链；第三，超过预算时生成结构化 checkpoint；第四，组装 checkpoint、最近 Turn 和活动 Turn 发送给模型。这样设计是为了避免工具协议被截断，并保留审计和恢复能力。如果摘要失败，系统保留旧 checkpoint 和完整 transcript，只在本次请求视图中执行安全降级。

回答之前可以停顿两秒，然后说：

> 这个问题我分三点回答。

停顿不会扣分，没有结构地连续说才会降低表达效果。

---

## 十、自我介绍推荐版本

> 面试官您好，我主要学习和实践 Java 与 AI Agent 工程开发，熟悉 Java、Spring Boot、MyBatis，以及 Spring AI、RAG、MCP 和工具调用等技术。
>
> 我重点做了两个项目。第一个是 sk-hermes，我没有使用 Spring AI，而是基于 Java、OkHttp 和 Jackson 从底层实现模型通信、function calling、多轮工具循环、非破坏性上下文管理、长期记忆、Skill 和 MCP 接入。这个项目主要帮助我理解 Agent 的底层运行机制。
>
> 第二个是基于 Spring AI Alibaba 的智能 OnCall 系统，我主要实现了 Agentic RAG 知识库和 Supervisor、Planner、Executor 多 Agent 故障分析流程，同时处理了会话线程安全和 SSE 流式输出。
>
> 我希望后续继续从事 Java AI 应用和 Agent 工程方向的开发。

建议控制在 50～70 秒。

---

## 十一、简历修改建议

### 1. 上下文管理

删除：

> Level 1 规则摘要，零 token 成本；Level 2 LLM 语义压缩兜底。

替换为：

> **非破坏性上下文管理：将完整 transcript 与模型请求上下文分离，按 Turn 原子保护 tool call/result；较旧 completed Turns 生成结构化 checkpoint，支持候选校验、失败安全降级和 Session 持久化。**

### 2. 自进化系统

推荐写法：

> **受控学习系统：成功 turn 只生成带来源、证据、指纹和出现次数的 `PENDING` 候选，不自动修改正式 Memory 或 Skill；候选通过人工审核或独立评测后才允许晋升，从而降低低质量知识污染。**

### 3. 删除重复标题

当前存在类似：

```text
Agent 对话引擎：Agent 对话引擎：
两级上下文压缩：两级上下文压缩：
```

需要清理。

### 4. 不要堆没有准备好的关键词

简历出现以下词汇后，面试官都可能深入追问：

- Agentic RAG；
- rerank；
- Parent-Child Chunk；
- ReAct；
- Plan-Execute-Replan；
- Multi-Agent；
- MCP；
- 有界记忆与显式整理；
- SDD。

每个技术点至少需要准备：

```text
是什么
为什么使用
代码如何实现
失败情况
替代方案
```

---

## 十二、下一次面试前必须准备的问题

1. Spring AI 和 Spring AI Alibaba 有什么区别？
2. 为什么智能 OnCall 选择 Spring AI Alibaba？
3. 为什么 sk-hermes 不使用 Spring AI？
4. 一次完整 tool calling 的协议消息顺序是什么？
5. ContextCheckpoint 是什么，如何生成和发送？
6. 压缩失败如何保证 transcript 不丢失？
7. 长期记忆和短期上下文有什么区别？
8. Skill、Tool 和 Memory 的职责边界是什么？
9. Supervisor、Planner、Executor 如何共享状态并防止死循环？
10. SDD 如何保证模型生成的代码符合需求？

每个问题准备三个版本：

- 30 秒结论；
- 90 秒完整回答；
- 深入追问、失败场景和方案权衡。

---

## 十三、改进优先级

### P0：必须立即完成

1. 删除简历中旧版“两级上下文压缩”描述；
2. 统一简历、代码和面试口径；
3. 准备当前 checkpoint 非破坏性压缩流程；
4. 准备 Spring AI 与 Spring AI Alibaba 的区别；
5. 根据实际代码重新梳理 Supervisor、Planner、Executor 调用链。

### P1：显著提高通过率

1. 重写一分钟自我介绍；
2. 每个项目准备一张调用链图；
3. 每个技术点准备设计原因、异常场景和权衡；
4. 练习消除“呃、就是、然后”；
5. 为项目准备测试结果或可量化指标。

### P2：增强项目可信度

1. 说明参考 Hermes 后做了哪些修改；
2. 准备 RAG 的 topK、rerank、切块和评估方法；
3. 准备 MCP 连接生命周期和状态隔离；
4. 准备长期记忆污染、重复和容量整理问题；
5. 准备 Skill 下载和脚本执行的安全边界。

---

## 十四、最终结论

> 项目本身不是没有内容，而是没有通过面试表达把内容展示出来。尤其是旧版上下文压缩描述，严重影响了项目可信度。下一步应优先统一简历和当前代码，再围绕核心调用链，用“结论—流程—原因—异常”重新训练表达。
