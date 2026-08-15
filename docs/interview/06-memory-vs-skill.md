# 06 - Memory 与 Skill 两套系统的设计边界

## 面试问题

为什么要设计长期记忆（Memory）和 Skill 两套系统？为什么不能全部存 Memory？Skill 和 Memory 的边界是什么？

## 一句话回答

**Memory 解决"知道什么"，Skill 解决"会做什么"。**

## 为什么需要两种能力

两套系统在三个维度上完全不同：

| 维度 | Memory | Skill |
|------|--------|-------|
| 内容 | 单个事实、偏好 | 可复用的工作流、步骤 |
| 加载方式 | **全量注入** system prompt | **按需拉取**（skill_get） |
| 来源 | 会话结束 LLM 自动提取 | LLM 完成复杂任务后主动保存 |
| 存储 | 纯文本条目，`§` 分隔 | 结构化 SKILL.md + frontmatter + 版本号 |
| 容量 | 2200/1375 字符硬限制 | 无限制，可按目录组织 scripts/assets |
| 生命周期 | 显式保存，或候选经审核后晋升 → 使用 → 失效/替代 | 主动创建，或候选经评测后晋升 → 版本化使用 → 回滚 |

**关键区别是加载方式。** Memory 每轮对话都自动注入 system prompt，所以必须精炼短小。Skill 只有 LLM 决定"我现在需要这个技能"时才调用 `skill_get` 拉取，所以可以是一个完整手册。

代码层面：

```java
// Constants.java — 两套系统的职责提示词完全不同
MEMORY_GUIDANCE = "使用记忆工具保存长期有效信息：用户偏好、环境详情...
                  记忆内容会在每一轮对话中自动载入，因此内容需精简凝练"

SKILLS_GUIDANCE = "在完成复杂任务（5次以上工具调用）后，使用 skill_manage
                  将方法保存为技能，以便下次重用。不维护的技能会变成负担。"

// Agent.java — Memory 全量注入，Skill 不注入
prompt.append(memoryManager.getSystemPromptSnapshot());  // 每轮都带
// Skill 不在这里，LLM 需要时自己调 skill_get

// SkillTool.java — Skill 是按需拉取的
private static String getSkill(Map<String, Object> args) {
    Skill skill = skillManager.getSkill(name);  // LLM 主动调用才返回
    return content;
}
```

## 为什么不能全部存 Memory

场景：用户教 Agent 怎么部署这个项目。

用户说"每次部署你要这样做"：

```
1. mvn package 构建 JAR
2. docker build -t sk-hermes . 构建镜像
3. 检查 ECR 登录状态: aws ecr get-login-password | docker login ...
4. docker tag sk-hermes:latest xxx.ecr.us-east-1.amazonaws.com/sk-hermes:latest
5. docker push xxx.ecr.us-east-1.amazonaws.com/sk-hermes:latest
6. aws ecs update-service --cluster hermes --service sk-hermes --force-new-deployment
7. 等 ECS 服务稳定后检查运行状态
```

如果全部存 Memory，这段 500 字的部署指南会被拼进 system prompt，**每轮对话**都带着——用户问"今天天气怎么样"，system prompt 里也有完整的 AWS 部署步骤。2200 字符限制很快耗尽，后续真正有用的记忆也会因容量不足而被拒绝保存。

如果存成 Skill，这段内容躺在 `skills/deploy/SKILL.md` 里，不占 system prompt 的 token。只有用户说"帮我部署一下"时，LLM 才调 `skill_get("deploy")` 拉取步骤，按步骤执行。

**本质上是上下文经济学：** system prompt 的 token 空间是稀缺资源。Memory 是高频使用的背景信息，值得每轮占用；Skill 是低频调用的操作手册，用时再加载。

## Memory 和 Skill 的边界

**一条直观判断标准：内容是"补全上下文"还是"教导操作"。**

- Memory = 补全上下文：让 LLM 知道"用户叫张三"、"项目用 Java 21"、"偏好暗色主题"——这些是 LLM 推理决策的背景信息。
- Skill = 教导操作：让 LLM 学会"怎么部署"、"怎么排查 MCP 连接超时"——这些是完成具体任务的操作手册。

## 实际例子

用户和 Agent 合作了一段时间后：

**Memory 里有：**

```markdown
### User Memory
- 用户叫张三，后端开发
- 偏好日志用英文、注释用中文
- 项目使用 Java 21 + Maven，部署在 AWS ECS

### Project Memory
- deploy Skill 调试了 3 次才稳定，主要坑是 ECR 登录超时
- ECS 服务名 sk-hermes，cluster 名 hermes
```

**Skill 里有：**

```
skills/deploy/SKILL.md:
  name: deploy
  description: 部署 sk-hermes 到 AWS ECS
  version: 3
     Steps
  1. mvn package -DskipTests
  2. docker build -t sk-hermes .
  ...

skills/troubleshoot-mcp/SKILL.md:
  name: troubleshoot-mcp
  description: MCP 连接超时排查流程
  ...
```

用户说"帮我部署一下"的完整流程：

1. **Memory 提供上下文**：LLM 知道当前项目是 sk-hermes、用 Maven、部署在 ECS
2. **LLM 主动拉取 Skill**：调 `skill_get("deploy")` 拿到具体部署步骤
3. **结合两者执行**：上下文（Memory 里有 ECS cluster 名和 service 名）+ 操作手册（Skill 里有步骤），一步一步执行，不需要问用户任何问题

如果全存 Memory：部署指南占满 system prompt，真正有用的背景信息（cluster 名、service 名）会因容量不足无法保存，Agent 还必须先整理长条目。

## 总结

Memory 和 Skill 不是"哪个好"的二选一，而是解决不同粒度的问题：

- Memory = 背景知识，高频使用，全量注入，精炼短小
- Skill = 方法技能，低频调用，按需拉取，完整详尽

把 Skill 当 Memory 存的代价是浪费 token 空间、挤掉真正有价的背景信息。把 Memory 当 Skill 存的问题是需要 LLM 主动搜索才能找到，而背景信息应该在任何对话中都能被"自动感知"。
