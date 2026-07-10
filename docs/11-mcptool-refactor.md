# MCPTool 重构记录

## 背景

`MCPTool` 作为 Agent 与外部 MCP 服务器的网关，负责发现、列出和调用远程 MCP 工具。初始实现存在两个问题，导致"打开百度 → 搜索"这类需要多次 MCP 调用的任务无法完成。

## 问题与根因

### 问题一：SSE 连接泄漏

每次 `mcp_call` / `mcp_list_tools` 创建新的 `HttpClientStreamableHttpTransport` + `McpSyncClient`，用完不关闭。SSE 长连接持续存活，服务端定期 ping → 客户端被动 pong → 日志无限刷屏。

### 问题二：跨调用会话丢失（核心问题）

#### 先理解"状态"：一个不涉及网络的比喻

想象你去银行柜台办业务：

- 走到 **柜台 A** 说"查余额" → 柜员查到结果
- 然后说"帮我转 100 块"——但你**换到了柜台 B**（一个新柜员）
- 柜台 B 完全不认识你，不知道你刚查过余额，你得**重新取号排队**

程序跟 MCP 服务器交互也是一样的道理：你在一个"通道"里打开百度、获取页面内容，但换到另一个"通道"时，服务器不认识你，打开的页面全丢了。

#### 技术原理：SSE 连接与会话

MCP 服务器和客户端之间通过 **SSE（Server-Sent Events，服务端推送事件）** 建立一条长连接。你可以把 SSE 理解为一条**专线电话**：拨通后两端持续在线，服务端不挂断，随时可以发消息。

**关键点**：Playwright 这类有状态的 MCP 服务器，把每条 SSE 连接视为一个**独立会话（session）**。一个 session 就是一个独立的小世界——里面有自己打开的网页、页面截图中元素的定位引用（ref）、浏览器标签页等。

- **session A**：打开百度 → 页面里有搜索框 ref=e36
- **session B**：全新空白浏览器 → `about:blank`，什么都没有

原来的代码：每次调用 `mcp_call` → 创建新 SSE 连接 → 新 session → 新的空白浏览器 → 之前的页面全丢了。

Agent 执行"搜索百度"这类需要多步操作的任务时：
1. `mcp_call(browser_navigate)` → 新 SSE 连接 → session A → 打开百度首页
2. `mcp_call(browser_type, ref=e36)` → **又**新 SSE 连接 → session B → 浏览器空白，ref=e36 不存在
3. `mcp_call(browser_snapshot)` → **又**新 SSE 连接 → session C → 还是空白
4. ...每次换新 session，永远完成不了任务

## 解决方案

**核心思路**：`McpSyncClient` 从"每次创建/销毁"改为"按 server 名缓存复用"。

### 具体改动

| 项目 | 改前 | 改后 |
|---|---|---|
| Client 生命周期 | 每次调用 new → close | `getOrCreateClient()` 首次创建后缓存 |
| 连接复用 | 无 | `Map<String, McpSyncClient>` 按 server 名索引 |
| 浏览器状态 | 每次新会话，页面丢失 | 同一 SSE 连接跨调用保持状态 |
| 异常处理 | 无清理 | `clients.remove(serverName)` 移除失效 client |
| 工具数量 | 4 个 | 5 个（新增 `mcp_close_server`） |

### `getOrCreateClient` 方法

```java
private static McpSyncClient getOrCreateClient(String serverName, String url) {
    McpSyncClient cached = clients.get(serverName);
    if (cached != null) {
        return cached;                    // 命中缓存，直接复用
    }
    // 首次访问：创建 transport + client + initialize
    var transport = HttpClientStreamableHttpTransport.builder(url).build();
    McpSyncClient client = McpClient.sync(transport).build();
    client.initialize();
    clients.put(serverName, client);      // 缓存
    return client;
}
```

### 新增工具：`mcp_close_server`

手动关闭指定 MCP 服务器的 SSE 连接，释放资源。

## 额外改进

同一轮重构中还完成了与 MemoryTool、FileTool 的一致性对齐：

- 删除注释掉的构造函数
- handler 方法统一 `private static`，使用 `MCPTool::methodName` 静态引用
- `listServers` 保持无参（`args -> listServers()`），其余方法统一 `(Map<String, Object>)` 签名
- 添加 `validateRequired` 参数校验 + catch 块日志记录
- 类注释详细（核心概念、注册工具表、设计要点），方法注释精简
