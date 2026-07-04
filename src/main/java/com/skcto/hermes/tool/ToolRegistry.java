package com.skcto.hermes.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.ToolEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * 工具注册表 — 管理 Agent 可用的所有工具（Tool）
 * <ul>设计模式：饿汉式单例
 *   <p>整个应用只有一个 ToolRegistry 实例 — 工具注册信息必须全局共享</p>
 *   <p>饿汉式 — 类加载时就创建实例，线程安全，无需加锁</p>
 *   <p>通过 {@link #getInstance()} 获取唯一实例</p>
 * </ul>
 *
 * <p>字段设计</p>
 * <ul>
 *   <li>{@code tools} — 实例字段，存储已注册的工具。用 Map 结构，按工具名快速查找（O(1)）</li>
 *   <li>{@code mapper} — 静态字段，ObjectMapper 是线程安全的，全局共享一个实例（避免重复创建）</li>
 * </ul>
 *
 * <h3>使用示例</h3>
 * <pre>{@code
 *   // ① 获取单例并注册工具（通常在应用启动时执行）
 *   ToolRegistry registry = ToolRegistry.getInstance();
 *   registry.register(new ToolEntry("search", ...));
 *
 *   // ② Agent 收到 LLM 的工具调用请求，通过 dispatch 执行
 *   String result = ToolRegistry.getInstance().dispatch("search", params);
 *
 *   // ③ 工具内部，序列化为 JSON 返回给 LLM
 *   String json = ToolRegistry.toolResult(Map.of("temperature", 25));
 *   // → {"temperature":25}
 * }</pre>
 */
public class ToolRegistry {

    private static final Logger logger = LoggerFactory.getLogger(ToolRegistry.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private static final ToolRegistry instance = new ToolRegistry();

    //存储已经注册的工具
    private final Map<String, ToolEntry>  tools = new HashMap<>();

    private ToolRegistry() {
        // 私有构造函数，防止外部实例化
    }

    /**
     * 获取单例实例
     *
     * @return 全局唯一的 ToolRegistry 实例
     */
    public static ToolRegistry getInstance() {
        return instance;
    }

    /**
     * 注册工具到注册表，
     *
     *注册后可通过 {@link #dispatch(String, Map)} 调用。
     *<p>若同名工具已存在，会覆盖并记录警告日志<p/>
     *
     * @param toolEntry 工具定义（包含名称、描述、参数 schema、执行函数）
     */
    public void register(ToolEntry toolEntry) {

        String toolEntryName = toolEntry.getName();

        if (tools.containsKey(toolEntryName)) {
            logger.warn("工具 {} 已经注册，覆盖原有注册", toolEntryName);
        }
        tools.put(toolEntryName, toolEntry);
        logger.info("工具 {} 注册成功", toolEntryName);
    }

    /**
     * 获取所有已注册工具的名称列表，
     *
     * @return List.of(工具名称)  列表（返回新列表，修改不影响内部状态）
     */
    public List<String> getAllToolNames() {
        return new ArrayList<>(tools.keySet());
    }

    /**
     * 工具执行结果序列化为 JSON 字符串
     *
     * <p>工具内部调用此方法，将执行结果（任意 Java 对象，尤指使用map封装成k:v类型的对象）转为 JSON<p/>
     *
     *
     * @param data 工具执行结果（Map、POJO 等任意对象）
     * @return JSON 字符串，序列化失败时返回错误 JSON
     */
    public static String toolResult(Object data){
        try {
            return mapper.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            return "{\"error\":\"Failed to serialize result\"}";
        }
    }

    /**
     * 构造工具执行失败的错误 JSON，让 LLM 知道工具调用失败及原因。
     *
     * @param message 错误描述
     * @return 错误 JSON 字符串
     */
    public static String toolError(String message){
        try {
            return mapper.writeValueAsString(Map.of("error",message));
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 根据工具名查找并执行工具，
     *
     * Agent 收到 LLM 的 tool_calls 后，调用此方法执行对应工具。
     * <ul>
     *   <li>根据 toolName 从注册表中查找 {@link ToolEntry}</li>
     *   <li>执行结果序列化为 JSON（工具内部调用{@link #toolResult(Object)}）</li>
     * </ul>
     *
     * @param toolName   工具名称（对应 LLM 返回的 function.name）
     * @param toolParams 工具参数（对应 LLM 返回的 function.arguments 解析后的 Map）
     * @return 工具执行结果的 JSON String
     */
    public String dispatch(String toolName, Map<String, Object> toolParams) {
        ToolEntry toolEntry = tools.get(toolName);
        if (toolEntry == null) {
            return toolError("没找到 "+ toolName +"工具");
        }
        return toolEntry.getHandler().apply(toolParams);
    }

    /**
     * 注册的工具暴露给大模型
     *<p>根据工具名集合，生成 OpenAI function calling 格式的工具定义列表</p>
     *
     * <pre>{@code
     * [
     *   {
     *     "type": "function",
     *     "function": {
     *       "name": "工具名",
     *       "description": "工具用途说明",
     *       "parameters": { JSON Schema 参数定义 }
     *     }
     *   }
     * ]
     * }</pre>
     *
     * @param toolNames 工具名集合Set
     * @return 工具定义列表（Map 格式，可直接序列化为 JSON）
     */
    public List<Map<String, Object>> getDefinitions(Set<String> toolNames) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (String name : toolNames.stream().sorted().toList()){
            ToolEntry toolEntry = tools.get(name);
            Map<String, Object> functionMap = new HashMap<>();
            functionMap.put("type", "function");

            Map<String, Object> schemaWithName = new HashMap<>(toolEntry.getSchema());
            schemaWithName.put("name", name);

            functionMap.put("function", schemaWithName);
            result.add(functionMap);
        }
        return result;
    }

    /**
     * 初始化工具注册表，注册所有内置工具。
     *
     * <p>在应用启动时调用一次，将 {@link FileTool} 和 {@link MemoryTool}
     * 中的所有工具注册到单例实例中，使 LLM 可通过工具调用使用这些能力。
     *
     * <p>注册的工具集：
     * <ul>
     *   <li><b>文件操作</b> — read_file, write_file, search_files, grep_files</li>
     *   <li><b>记忆管理</b> — memory_save, memory_search, memory_get, memory_delete, memory_replace</li>
     * </ul>
     */
    public static void initialize(){
        FileTool.registerTo(instance);
        MemoryTool.registerTo(instance);
    }
}
