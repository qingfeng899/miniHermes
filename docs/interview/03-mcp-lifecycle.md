# 03 - MCP 长连接的生命周期、断线重连与会话隔离

## 一、长连接的生命周期管理

    连接创建

MCP 连接在 `MCPTool.getOrCreateClient()` 中按需创建：

```java
private static McpSyncClient getOrCreateClient(String serverName, String url) {
    McpSyncClient cached = clients.get(serverName);  // 查缓存
    if (cached != null) return cached;
    // 创建 HTTP SSE 长连接
    var transport = HttpClientStreamableHttpTransport.builder(url).build();
    McpSyncClient client = McpClient.sync(transport).build();
    client.initialize();  // MCP 握手：能力协商 + 协议版本确认
    clients.put(serverName, client);
    return client;
}
```

**Transport 类型**：`HttpClientStreamableHttpTransport`，底层基于 HTTP + SSE（Server-Sent Events）。SSE 协议本身是长连接 — 客户端发起 HTTP 请求后服务端保持连接打开，通过事件流持续推送数据。

**缓存策略**：按 `serverName` 缓存，一个 server 一个连接。缓存在 `MCPTool` 的 `private static final Map<String, McpSyncClient> clients` 中，是静态字段，JVM 级别单例。

**触发时机**：
- LLM 调用 `mcp_list_tools` 时 → `listTools()` → `getOrCreateClient()`
- LLM 调用 `mcp_call` 时 → `callTool()` → `getOrCreateClient()`

简言之：**首次使用时懒加载，之后复用。**

    连接销毁

三种销毁路径：

| 方式 | 触发 | 是否 close() |
|------|------|-------------|
| 主动关闭 | LLM 调用 `mcp_close_server` 工具 | 是 |
| 被动移除 | `listTools()` / `callTool()` 抛异常时 `clients.remove(serverName)` | **否** |
| JVM 退出 | 进程终止，连接自然断开 | 否（无 shutdown hook） |

被动移除时不调用 `client.close()` 是一个**资源泄漏点**：底层的 HTTP 连接和 SSE 流没有被正确关闭，GC 不一定能立即回收。

    生命周期全貌

```
应用启动 → 无连接
    ↓
LLM 首次调用 mcp_list_tools/mcp_call
    ↓
getOrCreateClient() → 创建连接 → initialize() → 缓存
    ↓
后续调用 → 复用缓存中的连接
    ↓
[异常断开] → clients.remove(serverName)，不 close
    ↓
下次调用 → 缓存未命中 → 重新创建连接（惰性恢复）
    ↓
[应用关闭] → 无清理逻辑，进程终止自然断开
```

---

## 二、断线重连机制

**结论：没有主动重连机制，只有惰性恢复。**

    当前的"恢复"逻辑

```java
// MCPTool.callTool() 和 listTools() 的 catch 块
} catch (Exception e) {
    clients.remove(serverName);  // 移除失效缓存
    logger.error("MCP 调用工具失败: {}", e.getMessage(), e);
    return ToolRegistry.toolError("tool调用失败: " + e.getMessage());
}
```

流程是：**调用失败 → 移除缓存 → 返回错误给 LLM → LLM 决定是否重试 → 如果重试再走到 getOrCreateClient → 重新创建连接。**

这是**惰性/被动恢复**，不是真正的重连。问题在于：

1. **LLM 不一定会重试**：LLM 收到错误后可能直接告诉用户"工具调用失败"，而不会再次发起同一个调用。用户需要重新发消息才能触发重连。
2. **失败时没有 close**：被移除的失效 client 没有被 close，底层 Socket 资源泄漏。
3. **没有退避策略**：如果 MCP server 真的挂了，LLM 每次重试都会立即尝试创建新连接，没有指数退避、没有重试上限。
4. **没有心跳检测**：连接可能在两次调用之间已经断开（TCP 半开连接），但直到下一次实际调用才会发现。这期间的静默期内系统以为连接正常，但其实已经不可用。

    为什么这么设计

这是工程上的取舍。MCP 连接的生命周期和 Agent 的工具调用周期是耦合的 — 只有在 LLM 决定调用工具时才会用到连接。不像数据库连接池那样有独立的后台线程做健康检查。对当前场景（单用户 + 本地 MCP server）来说，惰性恢复足够用；对生产环境多用户场景则不够健壮。

    可改进的方向

1. **心跳 + 主动重连**：后台定时任务周期性 ping MCP server（调用 `client.ping()` 或发一个轻量请求），发现断开后立即重建连接。
2. **指数退避重试**：在 `getOrCreateClient` 层面加重试逻辑，失败后按 1s → 2s → 4s → ... 退避重试，上限 N 次。
3. **资源正确释放**：异常时先 `client.close()` 再 `remove`，确保底层连接被关闭。
4. **连接池化**：每个 server 维护一个连接池而非单连接，一个连接断开时切换到池中另一个。

---

## 三、多会话并发隔离

**结论：没有会话隔离。所有用户共享同一个 MCP 连接和同一个服务端 session。**

    当前架构

```
飞书用户 A ──→ Agent A ──→ ToolRegistry.dispatch("mcp_call")
飞书用户 B ──→ Agent B ──→ ToolRegistry.dispatch("mcp_call")
                                ↓
                          MCPTool.callTool()
                                ↓
                   clients.get("playwright")  ← 同一条连接！
                                ↓
                    远程 MCP Server（同一个 session）
```

`MCPTool` 的两个核心缓存都是**静态字段**：

```java
private static final Map<String, MCPServer> servers = new HashMap<>();
private static final Map<String, McpSyncClient> clients = new HashMap<>();
```

这意味着：
- JVM 内所有 Agent 实例共享同一组 MCP 连接
- CLI Agent、FeishuAgent（多用户）全都走到同一条 SSE 连接
- 远程 MCP server 端只看到一个客户端，无法区分是哪个用户

    具体问题

**以 Playwright MCP server 为例**：如果用户 A 调用 `browser_navigate("https://example.com")`，这会改变服务端浏览器实例的当前页面。用户 B 随后调用 `browser_snapshot()` 会拿到用户 A 打开的页面内容 — 两个用户的浏览器状态互相串扰。

**以文件系统 MCP server 为例**：server 端维护的工作目录对所有用户共享，用户 A 切换了目录会影响到用户 B。

    线程安全问题

`clients` 和 `servers` 都是普通 `HashMap`，不是 `ConcurrentHashMap`。`getOrCreateClient()` 没有同步：

```java
// 竞态条件示例：
// 线程 A: clients.get("playwright") == null  → 创建 clientA
// 线程 B: clients.get("playwright") == null  → 创建 clientB
// 线程 A: clients.put("playwright", clientA)
// 线程 B: clients.put("playwright", clientB)  → 覆盖！clientA 泄漏
```

多用户并发调用时可能创建多个连接，前一个被覆盖导致泄漏。

    为什么要这样设计

当前系统是**单用户场景优先**的架构：
- CLI 模式：一次只有一个用户在对话
- 飞书模式：虽然多用户，但 MCP server（Playwright）也是本地单实例

设计上假设"同一时间只有一个 Agent 在密集使用 MCP 工具"，没有考虑真正的多租户隔离。

    可改进的方向

**方案 1：会话级连接（session-scoped client）**

把 `clients` 从静态 Map 改为实例属性，每个 Agent 持有自己的连接：

```java
// 从 static 改为实例字段
private final Map<String, McpSyncClient> clients = new HashMap<>();
```

代价是每个飞书用户都会创建一个独立的 MCP 连接，连接数会膨胀。适合连接数少、需要强隔离的场景。

**方案 2：连接池 + Session ID 路由**

维持共享连接，但在 MCP 请求中携带 session 标识：

```java
// 在 mcp_call 参数中加入 sessionId
Map<String, Object> request = new HashMap<>();
request.put("sessionId", agentSessionId);
request.put("tool", toolName);
request.put("arguments", args);
```

MCP server 端根据 sessionId 做状态路由（如果 server 支持的话）。问题是：大部分 MCP server 没有这个能力，需要 server 端配合改造。

**方案 3：无状态化工具调用**

让 LLM 在每次工具调用时自包含上下文，不依赖服务端 session 状态。比如 `browser_navigate` 每次传完整 URL，而不是依赖"当前页面"状态。这是协议层面的约定，不依赖连接隔离。

**方案 4：加锁串行化 + ThreadLocal（当前场景最低成本改进）**

短期内用 `ConcurrentHashMap` + `synchronized` 保证线程安全，用 ThreadLocal 给每个请求标记来源 session，至少能在日志中区分是哪个用户的操作。然后在 Agent 层面限制"一个 MCP server 同时只被一个 Agent 使用"，用分布式锁或本地信号量排队。

---

## 四、面试追问预判

    Q: 如果我想让多个用户同时用同一个 Playwright MCP server，且互不干扰，怎么设计？

**答**：核心是让 MCP server 端也能区分用户。两个思路：

1. **Server 端多实例**：每个用户在服务端启动一个独立的浏览器实例，通过不同的 MCP 连接连到不同实例。相当于把"隔离"的职责放在连接层，每个连接对应一个沙箱。
2. **协议层带 token**：在 `getOrCreateClient` 创建 transport 时通过 HTTP header 注入用户标识（如 `X-Session-Id`），MCP server 根据 header 做 session 路由。需要 server 端配合支持。

    Q: 为什么不用 WebSocket 而用 SSE？

**答**：这不是我选的，是 MCP Java SDK（`io.modelcontextprotocol.sdk:mcp:0.18.1`）的默认实现。`HttpClientStreamableHttpTransport` 底层是 HTTP + SSE，单向推送（server → client），客户端通过标准 HTTP POST 发请求。相比 WebSocket 全双工，SSE 的优势是更简单的实现和更好的 HTTP 基础设施兼容（代理、负载均衡等不需要特殊配置），对 MCP 这种"客户端请求-服务端响应+推送"的模式足够用了。

    Q: 断线重连如果加上退避策略，你担心什么问题？

**答**：担心两个问题。一是 **thundering herd** — 如果 MCP server 短暂重启，多个 Agent 同时发现断线，同时重连打爆 server。需要加 jitter（随机抖动）。二是 **LLM 等待超时** — 如果退避到第 4 次已经等了 8 秒，LLM 的 HTTP 请求可能已经超时了，返回给用户的错误信息里需要诚实告知"正在重连中，请稍后重试"，而不是让用户以为功能坏了。
