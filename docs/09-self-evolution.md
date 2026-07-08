# Hermes Agent 自进化流程

## 概述

Hermes 的自进化系统由三个模块协作完成：

| 模块 | 职责 |
|---|---|
| `TrajectoryCollector` | 异步收集对话轨迹，双文件分流存储 |
| `KnowledgeExtractor` | 会话结束后通过 LLM 提取洞察、记忆、技能候选 |
| `MemoryManager` | 持久化记忆，供后续会话的 system prompt 注入 |

## 完整流程

```
[会话开始]
     │
     ▼
Agent.run()
     │
     ├──→ TrajectoryCollector.startSession(sessionId, model)
     │       创建 TrajectorySession，存入 activeSessions
     │
     ▼
[消息循环]
     │
     ├──→ TrajectoryCollector.addMessage(sessionId, message)
     │       每轮模型回复 + 工具结果都追加到轨迹中
     │
     ▼
[会话结束]
     │
     ├──→ TrajectoryCollector.endSession(sessionId, completed)
     │        │
     │        ├── completed=true  → 轨迹 → trajectory_samples.jsonl
     │        ├── completed=false → 轨迹 → failed_trajectories.jsonl
     │        │
     │        └── [后台守护线程] 异步写入磁盘
     │
     └──→ KnowledgeExtractor.onSessionEnd(sessionId, history)  ← 仅 completed=true
              │
              ├──→ 提取洞察 (insights)
              │       从对话中总结关键发现，如"用户偏好 xx 格式"
              │
              ├──→ 保存记忆 (MemoryManager)
              │       将洞察写入 MEMORY.md / USER.md
              │       下次会话时通过 system prompt 注入上下文
              │
              └──→ 识别技能候选 (skillCandidate)
                      条件：工具调用 ≥ 3 次、用户消息 ≥ 2 条、总消息 ≥ 6 条
                      满足条件时提取可复用技能模式
```

## 数据流向

```
用户对话 ──→ conversationHistory ──→ SessionManager.saveSession()
                 │                           ↓
                 │                    ~/.skhermes/memory/sessions/<id>.json
                 │
                 ├──→ TrajectoryCollector ──→ trajectory_samples.jsonl
                 │                            failed_trajectories.jsonl
                 │
                 └──→ KnowledgeExtractor ──→ MemoryManager
                                                  ↓
                                             MEMORY.md
                                             USER.md
                                                  ↓
                                        下次会话 system prompt 注入
```

## completed 标志的双文件分流

| completed | 目标文件 | 含义 |
|---|---|---|
| `true` | `trajectory_samples.jsonl` | 正常结束，用于后续学习和分析 |
| `false` | `failed_trajectories.jsonl` | 异常终止（超最大轮次、IOException），用于排查问题 |

## 触发条件

### 知识提取触发条件（自动）

- 会话至少 1 条消息即可触发洞察提取
- 最多提取 5 条洞察

### 技能候选触发条件

- 工具调用次数 ≥ 3
- 用户消息数量 ≥ 2
- 总消息数量 ≥ 6

## 文件结构

```
~/.skhermes/
├── memories/
│   ├── MEMORY.md           ← 系统级记忆（环境信息、学习模式）
│   ├── USER.md             ← 用户级记忆（偏好、个人信息）
│   └── sessions/
│       └── <sessionId>.json
├── trajectories/
│   ├── trajectory_samples.jsonl   ← 正常轨迹样本
│   ├── failed_trajectories.jsonl  ← 失败轨迹
│   └── compressed/                ← 预留：压缩归档
└── config.yaml
```

## 相关类

| 类 | 包路径 |
|---|---|
| `Agent` | `com.skcto.hermes.agent.Agent` |
| `TrajectoryCollector` | `com.skcto.hermes.collector.TrajectoryCollector` |
| `KnowledgeExtractor` | `com.skcto.hermes.extract.KnowledgeExtractor` |
| `MemoryManager` | `com.skcto.hermes.manager.MemoryManager` |
| `SessionManager` | `com.skcto.hermes.manager.SessionManager` |
| `TrajectorySession` | `com.skcto.hermes.bean.TrajectorySession` |
| `TrajectoryEntry` | `com.skcto.hermes.bean.TrajectoryEntry` |
| `ExtractionResult` | `com.skcto.hermes.bean.ExtractionResult` |

目前 session JSON 文件写入了但从未被消费。

链路是：

persistSession()
→ getSession(sessionId)     // 新建或从磁盘加载 Session
→ 把 conversationHistory 全量拷入 Session
→ saveSession()             // 覆盖写入 <sessionId>.json

但 sessionId 每次启动都是新 UUID（"cli" + random），所以：
- 同一次运行中，getSession 走内存缓存，不会读磁盘
- 下次启动是新 ID，永远不会加载旧文件

结论：sessions 文件夹下的 JSON 是死数据——写了但没人读。真正承担自进化职责的是 TrajectoryCollector（轨迹样本）和
KnowledgeExtractor（提取记忆写入 MEMORY.md）。session JSON 目前只是一个未被使用的存档。