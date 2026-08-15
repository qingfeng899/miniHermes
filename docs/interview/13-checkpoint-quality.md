# 13 - Checkpoint v2 摘要质量门禁

## 30 秒回答

> 摘要最大的风险不是接口报错，而是返回合法 JSON 却遗漏关键细节。我把 checkpoint 升级为双通道：LLM 负责目标、事实、决策和开放问题等语义压缩；程序确定性提取路径、URL、版本号写入 `criticalArtifacts`。候选提交前还要验证 schema、覆盖边界、source digest、证据召回、重复与长度限制、源消息不变性和最终 Token 预算。任何失败都保留旧 checkpoint。

## 为什么提示词不够

“请保留重要信息”无法被程序验证。摘要读起来通顺，也可能悄悄把 `v1.2.3` 改成 `v1.2`，或漏掉 `/srv/hermes/config.yaml`。因此必须把可机械验证的信息从语义生成中拆出来。

## 双通道

```mermaid
flowchart LR
    A["completed Turns"] --> B["CriticalArtifactExtractor"]
    A --> C["LLM 结构化摘要"]
    B --> D["路径 / URL / 版本号"]
    C --> E["目标 / 事实 / 决策 / 约束 / 待办"]
    D --> F["CheckpointQualityValidator"]
    E --> F
    F -->|"通过"| G["提交 Checkpoint v2"]
    F -->|"拒绝"| H["保留旧 checkpoint"]
```

## 质量门禁

- schema version 为 2；
- 覆盖 ID 等于最后一个 eligible completed Turn；
- source digest 与消息 fingerprint 一致；
- `criticalArtifacts` 完整包含旧证据与新增证据；
- 各分区没有 null、空白和重复项；
- 分区数量、单项长度和 goal 长度受限；
- 摘要器没有修改源消息；
- 重新组装后没有超过硬输入预算。

## 为什么旧 v1 直接失效

Checkpoint 是可重建缓存，transcript 才是事实。v1 无法凭空补回过去遗漏的精确证据，因此恢复时丢弃旧派生状态、保留完整 transcript，等待重新生成，比伪造迁移更可靠。

## 如何评测

不以 ROUGE 为主，而验证状态不变量：

- exact artifact recall；
- constraint/open-question recall；
- hallucination count；
- compression ratio；
- checkpoint acceptance rate；
- 恢复后任务成功率。

当前测试覆盖精确证据提取、去重、遗漏拒绝、空项拒绝、模型异常、预算失败、源不可变和重启恢复。

## 代码定位

- `compress/CriticalArtifactExtractor.java`
- `compress/CheckpointQualityValidator.java`
- `compress/CompressionService.java`
- `compress/ContextManager.java`
- `bean/ContextCheckpoint.java`

## 简历表达

> 设计 Checkpoint v2 双通道摘要：LLM 归纳语义状态，程序确定性保留路径、URL 和版本号；通过覆盖边界、源指纹、证据召回、结构上限和 Token 预算构建质量门禁，避免合法但低质量的摘要污染后续上下文。
