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
 * MCP (Model Context Protocol) tool gateway.
 */
public class MCPTool {
    private static final Logger logger = LoggerFactory.getLogger(MCPTool.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private static final Map<String, MCPServer> servers = new HashMap<>();

    /**
     * 加载MCP服务器
     */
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

    public static void  registerTo(ToolRegistry registry) {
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
    }

    private static String listServers() {
        List<Map<String, String>> serverList = new ArrayList<>();
        for (MCPServer server : servers.values()) {
            serverList.add(Map.of("name", server.name, "url", server.url));
        }
        return ToolRegistry.toolResult(Map.of("servers", serverList));
    }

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
            var transport = HttpClientStreamableHttpTransport
                    .builder(server.url)
                    .build();

            McpSyncClient client = McpClient.sync(transport).build();
            client.initialize();

            McpSchema.ListToolsResult listToolsResult = client.listTools();
            List<McpSchema.Tool> tools = listToolsResult.tools();

            JsonNode result = mapper.valueToTree(tools);

            return ToolRegistry.toolResult(Map.of("tools", result.toString()));
        } catch (Exception e) {
            logger.error("MCP list tools failed: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Failed: " + e.getMessage());
        }
    }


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
            var transport = HttpClientStreamableHttpTransport
                    .builder(server.url)
                    .build();

            McpSyncClient client = McpClient.sync(transport).build();
            client.initialize();
            McpSchema.CallToolResult callToolResult = client.callTool(new McpSchema.CallToolRequest(toolName, arguments));
            List<McpSchema.Content> content = callToolResult.content();
            JsonNode result = mapper.valueToTree(content);

            return ToolRegistry.toolResult(Map.of("result", result.toString()));
        } catch (Exception e) {
            logger.error("MCP call tool failed: {}", e.getMessage(), e);
            return ToolRegistry.toolError("Call failed: " + e.getMessage());
        }
    }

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

