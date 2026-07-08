# Shutdown Hook 兜底设计

## 问题

会话进行中强制退出（Ctrl+C / kill）时：

| 数据 | 状态 |
|---|---|
| 本轮轨迹（TrajectoryEntry） | 丢失 — `endSession` 未执行，会话留在 `activeSessions` 内存中 |
| 守护线程队列中未处理条目 | 丢失 — `shutdown()` 没机会调用 |
| 当轮 session 增量 | 大部分已落盘（每轮 `persistSession`），最后一轮可能丢失 |

`completed=false` 的路径虽然已接入代码，但 JVM 强制终止时没有任何代码执行 `endSession(false)`。

## 方案

注册 JVM shutdown hook，在进程终止前将当前会话轨迹保存到 `failed_trajectories.jsonl`。

```java
// Agent 构造器中注册
Runtime.getRuntime().addShutdownHook(new Thread(() -> {
    if (!ended) {
        logger.info("检测到强制退出，保存失败轨迹...");
        endSession(false);
    }
}));
```

需要一个 `ended` 标志：正常 `exit` 和异常 `break` 走完 `endSession` 后置为 `true`，防止 shutdown hook 重复写入。

## 注意事项

1. **shutdown hook 执行时间极短** — JVM 可能在任意时刻被 `kill -9` 直接杀掉，hook 不保证一定执行
2. **不要做耗时操作** — 不要再请求模型、不要压缩文件
3. **与 `shutdown()` 的关系** — `endSession` 内部已调用 `trajectoryCollector.shutdown()`，会排空队列，无需额外处理
4. **`kill -9` vs `Ctrl+C`** — 前者完全无法拦截，后者和 `kill`（SIGTERM）可以触发 hook

## 暂缓实现原因

- 当前命令行模式为主，用户操作路径简单
- shutdown hook 行为在不同 OS/JVM 版本上可能有差异
- 后续若接入 Web/长连接模式，终止场景更复杂，需要配套的会话超时机制一起考虑
