package com.skcto.hermes.tool;


import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.ToolEntry;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * <h3>MCP 工具网关</h3>
 * <p>为 Agent 提供外部 MCP (Model Context Protocol) 服务器的接入能力。
 * 通过该工具，LLM 可以发现、列出和调用远程 MCP 服务器上注册的工具，
 * 从而突破本地工具集的限制，动态扩展 Agent 的能力边界。</p>
 *
 * <h3>核心概念</h3>
 * <ul>
 *     <li><b>MCP Server</b>：兼容 MCP 协议的远程工具服务器，通过 HTTP 暴露工具能力</li>
 *     <li><b>服务器注册</b>：通过环境变量 {@code MCP_SERVER_N_NAME} / {@code MCP_SERVER_N_URL}
 *         被动发现，或通过 {@code mcp_add_server} 工具动态添加</li>
 *     <li><b>工具代理</b>：将 MCP 服务器的工具列表和调用结果透传给 LLM，不做本地缓存</li>
 * </ul>
 *
 * <h3>注册的工具</h3>
 * <table>
 *     <tr><td>🖥️ mcp_list_servers</td><td>列出已配置的 MCP 服务器</td></tr>
 *     <tr><td>🔧 mcp_list_tools</td><td>列出指定 MCP 服务器上的工具</td></tr>
 *     <tr><td>⚡ mcp_call</td><td>调用指定 MCP 服务器的工具</td></tr>
 *     <tr><td>➕ mcp_add_server</td><td>动态添加 MCP 服务器</td></tr>
 *     <tr><td>❌ mcp_close_server</td><td>关闭 MCP 服务器连接</td></tr>
 * </table>
 *
 * <h3>设计要点</h3>
 * <ul>
 *     <li>纯静态工具类，无实例状态（与 {@code MemoryTool}、{@code FileTool} 一致）</li>
 *     <li>{@code McpSyncClient} 按 server 名缓存复用，同一 server 共享一个 SSE 长连接，
 *         保证浏览器等有状态工具跨调用保持上下文</li>
 *     <li>服务器列表存储在内存中，重启后需重新注册</li>
 * </ul>
 *
 * @see ToolRegistry
 */
public class MCPTool {
    private static final Logger logger = LoggerFactory.getLogger(MCPTool.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private static final Map<String, MCPServer> servers = new HashMap<>();
    private static final Map<String, McpSyncClient> clients = new HashMap<>();

    /** 从环境变量加载 MCP 服务器配置。 */
    public static void loadServers() {
        // Example: MCP_SERVER_1_NAME=filesystem, MCP_SERVER_1_URL=http://localhost:3001
        for (int i = 1; i <= 10; i++) {
            String name = System.getenv("MCP_SERVER_" + i + "_NAME");
            String url = System.getenv("MCP_SERVER_" + i + "_URL");
            if (name != null && url != null) {
                servers.put(name, new MCPServer(name, url));
            }
        }
    }

    /** 向 ToolRegistry 注册所有 MCP 工具。 */
    public static void registerTo(ToolRegistry registry) {
        loadServers();
        registry.register(new ToolEntry.Builder()
                .name("mcp_list_servers")
                .toolset("mcp")
                .schema(Map.of("description", "List configured MCP servers"))
                .handler(args -> listServers()).emoji("🖥️").build());

        registry.register(new ToolEntry.Builder()
                .name("mcp_list_tools")
                .toolset("mcp")
                .schema(Map.of("description", "List tools from an MCP server",
                        "parameters", Map.of("type", "object",
                                "properties", Map.of("server", Map.of("type", "string")),
                                "required", List.of("server"))))
                .handler(MCPTool::listTools).emoji("🔧").build());

        registry.register(new ToolEntry.Builder()
                .name("mcp_call")
                .toolset("mcp")
                .schema(Map.of("description", "Call an MCP tool",
                        "parameters", Map.of("type", "object",
                                "properties", Map.of(
                                        "server", Map.of("type", "string"),
                                        "tool", Map.of("type", "string"),
                                        "arguments", Map.of("type", "object")),
                                "required", List.of("server", "tool"))))
                .handler(MCPTool::callTool).emoji("⚡").build());

        registry.register(new ToolEntry.Builder()
                .name("mcp_add_server")
                .toolset("mcp")
                .schema(Map.of("description", "Add an MCP server",
                        "parameters", Map.of("type", "object",
                                "properties", Map.of(
                                        "name", Map.of("type", "string"),
                                        "url", Map.of("type", "string")),
                                "required", List.of("name", "url"))))
                .handler(MCPTool::addServer).emoji("➕").build());

        registry.register(new ToolEntry.Builder()
                .name("mcp_close_server")
                .toolset("mcp")
                .schema(Map.of("description", "Close connection to an MCP server",
                        "parameters", Map.of("type", "object",
                                "properties", Map.of("server", Map.of("type", "string")),
                                "required", List.of("server"))))
                .handler(MCPTool::closeServer).emoji("❌").build());
    }

    /** 列出所有已配置的 MCP 服务器。 */
    private static String listServers() {
        List<Map<String, String>> serverList = new ArrayList<>();
        for (MCPServer server : servers.values()) {
            serverList.add(Map.of("name", server.name, "url", server.url));
        }
        return ToolRegistry.toolResult(Map.of("servers", serverList));
    }

    /** 列出指定 MCP 服务器上的所有工具。 */
    private static String listTools(Map<String, Object> args) {
        String serverName = (String) args.get("server");

        String validationError = validateRequired("server", serverName);
        if (validationError != null) {
            return validationError;
        }

        MCPServer server = servers.get(serverName);
        if (server == null) {
            return ToolRegistry.toolError("Server not found: " + serverName);
        }

        try {
            McpSyncClient client = getOrCreateClient(serverName, server.url);

            McpSchema.ListToolsResult listToolsResult = client.listTools();
            List<McpSchema.Tool> tools = listToolsResult.tools();

            JsonNode result = mapper.valueToTree(tools);

            return ToolRegistry.toolResult(Map.of("tools", result.toString()));
        } catch (Exception e) {
            clients.remove(serverName);
            logger.error("MCP list tools failed: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Failed: " + e.getMessage());
        }
    }

    /** 调用指定 MCP 服务器上的工具。 */
    private static String callTool(Map<String, Object> args) {
        String serverName = (String) args.get("server");
        String toolName = (String) args.get("tool");

        String validationError = validateRequired("server", serverName, "tool", toolName);
        if (validationError != null) {
            return validationError;
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> arguments = (Map<String, Object>) args.getOrDefault("arguments", Map.of());

        MCPServer server = servers.get(serverName);
        if (server == null) {
            return ToolRegistry.toolError("Server not found: " + serverName);
        }

        try {
            McpSyncClient client = getOrCreateClient(serverName, server.url);

            McpSchema.CallToolResult callToolResult = client
                    .callTool(new McpSchema.CallToolRequest(toolName, arguments));
            List<McpSchema.Content> content = callToolResult.content();
            JsonNode result = mapper.valueToTree(content);

            return ToolRegistry.toolResult(Map.of("result", result.toString()));
        } catch (Exception e) {
            clients.remove(serverName);
            logger.error("MCP 调用工具失败: {}", e.getMessage(), e);
            return ToolRegistry.toolError("tool调用失败: " + e.getMessage());
        }
    }

    /** 动态添加一个 MCP 服务器。 */
    private static String addServer(Map<String, Object> args) {
        String name = (String) args.get("name");
        String url = (String) args.get("url");

        String validationError = validateRequired("name", name, "url", url);
        if (validationError != null) {
            return validationError;
        }

        servers.put(name, new MCPServer(name, url));
        return ToolRegistry.toolResult(Map.of("added", name, "url", url));
    }

    // ==================== Helper Methods ====================

    /** 获取或创建 MCP 客户端，按 server 名缓存复用同一 SSE 连接。 */
    private static McpSyncClient getOrCreateClient(String serverName, String url) {
        McpSyncClient cached = clients.get(serverName);
        if (cached != null) {
            return cached;
        }
        var transport = HttpClientStreamableHttpTransport.builder(url).build();
        McpSyncClient client = McpClient.sync(transport).build();
        client.initialize();
        clients.put(serverName, client);
        logger.info("MCP client created for server: {}", serverName);
        return client;
    }

    /** 关闭指定 MCP 服务器的连接。 */
    private static String closeServer(Map<String, Object> args) {
        String serverName = (String) args.get("server");

        String validationError = validateRequired("server", serverName);
        if (validationError != null) {
            return validationError;
        }

        McpSyncClient client = clients.remove(serverName);
        if (client != null) {
            client.close();
            logger.info("MCP client closed for server: {}", serverName);
            return ToolRegistry.toolResult(Map.of("closed", serverName));
        }
        return ToolRegistry.toolError("Server not connected: " + serverName);
    }

    /** 校验必填参数，失败时返回错误 JSON，成功返回 null。 */
    private static String validateRequired(Object... pairs) {
        for (int i = 0; i < pairs.length; i += 2) {
            String name = (String) pairs[i];
            String value = (String) pairs[i + 1];
            if (value == null || value.trim().isEmpty()) {
                return ToolRegistry.toolError(name + " 是必填项");
            }
        }
        return null;
    }

    record MCPServer(String name, String url) {
    }
}

