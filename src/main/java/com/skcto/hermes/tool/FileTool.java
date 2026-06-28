package com.skcto.hermes.tool;

import com.skcto.hermes.bean.ToolEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 文件操作工具类
 *
 * <p>提供文件读写、搜索、内容检索等功能。
 *
 * <p>主要方法：
 * <ul>
 *   <li>{@link #readFile(Map)} — 读取文件内容</li>
 *   <li>{@link #writeFile(Map)} — 写入文件内容</li>
 *   <li>{@link #searchFiles(Map)} — 按文件名模式搜索</li>
 *   <li>{@link #grepFiles(Map)} — 按内容正则搜索</li>
 * </ul>
 */
public class FileTool {
    public static final Logger logger = LoggerFactory.getLogger(FileTool.class);

    /** 最大文件大小限制：10MB */
    public static final long MAX_FILE_SIZE = 10 * 1024 * 1024;

    /** 搜索结果最大条数 */
    public static final int MAX_RESULTS = 100;

    /** 黑名单路径集合（敏感目录，禁止访问） */
    private static final Set<Path> PATH_BLACKLIST = Set.of(
            Paths.get(System.getProperty("user.home"), ".ssh").toAbsolutePath().normalize(),
            Paths.get(System.getProperty("user.home"), ".gnupg").toAbsolutePath().normalize(),
            Paths.get("/etc/passwd").toAbsolutePath().normalize(),
            Paths.get("/etc/shadow").toAbsolutePath().normalize()
    );

    /**
     * 读取文件内容
     *
     * @param args 参数 Map，包含：
     *             <ul>
     *               <li>path（必填）— 文件路径</li>
     *               <li>offset（可选）— 起始行号，从 1 开始，默认 1</li>
     *               <li>limit（可选）— 读取行数，默认 1000</li>
     *             </ul>
     * @return JSON 格式的操作结果
     */
    public static String readFile(Map<String, Object> args) {
        String pathStr = (String) args.get("path");

        // 类型安全检查
        int offset = args.get("offset") instanceof Number ? ((Number) args.get("offset")).intValue() : 1;
        int limit = args.get("limit") instanceof Number ? ((Number) args.get("limit")).intValue() : 1000;

        try {
            Path path = Paths.get(pathStr).toAbsolutePath().normalize();

            if (!isPathAllowed(path)) {
                return ToolRegistry.toolError("访问被拒绝：路径在黑名单中 - " + path);
            }

            if (!Files.exists(path)) {
                return ToolRegistry.toolError("文件不存在：" + pathStr);
            }

            if (!Files.isRegularFile(path)) {
                return ToolRegistry.toolError("不是常规文件：" + pathStr);
            }

            long size = Files.size(path);
            if (size > MAX_FILE_SIZE) {
                return ToolRegistry.toolError(String.format("文件过大：%d bytes（限制：%d bytes）", size, MAX_FILE_SIZE));
            }

            List<String> allLines = Files.readAllLines(path, StandardCharsets.UTF_8);

            int start = Math.max(0, offset - 1);
            int end = Math.min(allLines.size(), start + limit);

            List<String> resultLines = allLines.subList(start, end);
            String content = String.join("\n", resultLines);

            return ToolRegistry.toolResult(Map.of(
                    "content", content,
                    "path", path.toString(),
                    "offset", start + 1,
                    "total_lines", allLines.size(),
                    "returned_lines", resultLines.size(),
                    "truncated", end < allLines.size()
            ));

        } catch (IOException e) {
            logger.error("读取文件失败：{}", e.getMessage(), e);
            return ToolRegistry.toolError("读取失败：" + e.getMessage());
        } catch (Exception e) {
            logger.error("读取文件异常：{}", e.getMessage(), e);
            return ToolRegistry.toolError("系统错误：" + e.getMessage());
        }
    }

    /**
     * 写入文件内容
     *
     * @param args 参数 Map，包含：
     *             <ul>
     *               <li>path（必填）— 文件路径</li>
     *               <li>content（必填）— 写入内容</li>
     *               <li>append（可选）— 是否追加模式，默认 false（覆盖）</li>
     *             </ul>
     * @return JSON 格式的操作结果
     */
    public static String writeFile(Map<String, Object> args) {
        String pathStr = (String) args.get("path");
        String content = (String) args.get("content");
        boolean append = args.get("append") instanceof Boolean && (Boolean) args.get("append");

        try {
            Path path = Paths.get(pathStr).toAbsolutePath().normalize();

            if (!isPathAllowed(path)) {
                return ToolRegistry.toolError("访问被拒绝：路径在黑名单中 - " + path);
            }

            // 创建父目录
            Path parent = path.getParent();
            if (parent != null && !Files.exists(parent)) {
                Files.createDirectories(parent);
            }

            // 写入文件
            if (append) {
                Files.writeString(path, content, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            } else {
                Files.writeString(path, content, StandardCharsets.UTF_8);
            }

            return ToolRegistry.toolResult(Map.of(
                    "path", path.toString(),
                    "bytes_written", content.getBytes(StandardCharsets.UTF_8).length,
                    "append", append,
                    "success", true
            ));

        } catch (IOException e) {
            logger.error("写入文件失败：{}", e.getMessage(), e);
            return ToolRegistry.toolError("写入失败：" + e.getMessage());
        } catch (Exception e) {
            logger.error("写入文件异常：{}", e.getMessage(), e);
            return ToolRegistry.toolError("系统错误：" + e.getMessage());
        }
    }

    /**
     * 按文件名模式搜索文件
     *
     * @param args 参数 Map，包含：
     *             <ul>
     *               <li>pattern（必填）— 文件名 glob 模式（如 "*.java"）</li>
     *               <li>path（可选）— 搜索根目录，默认当前目录</li>
     *             </ul>
     * @return JSON 格式的搜索结果
     */
    public static String searchFiles(Map<String, Object> args) {
        String pattern = (String) args.get("pattern");
        String pathStr = (String) args.getOrDefault("path", ".");

        try {
            Path root = Paths.get(pathStr).toAbsolutePath().normalize();

            if (!isPathAllowed(root)) {
                return ToolRegistry.toolError("访问被拒绝：路径在黑名单中 - " + root);
            }

            if (!Files.exists(root)) {
                return ToolRegistry.toolError("目录不存在：" + pathStr);
            }

            if (!Files.isDirectory(root)) {
                return ToolRegistry.toolError("不是目录：" + pathStr);
            }

            // 预编译 PathMatcher，避免重复创建
            PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + pattern);
            List<String> results = new ArrayList<>();

            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (matcher.matches(file.getFileName())) {
                        results.add(file.toString());
                        if (results.size() >= MAX_RESULTS) {
                            return FileVisitResult.TERMINATE;
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    logger.debug("无法访问文件：{}", file);
                    return FileVisitResult.CONTINUE;
                }
            });

            return ToolRegistry.toolResult(Map.of(
                    "pattern", pattern,
                    "path", root.toString(),
                    "results", results,
                    "count", results.size(),
                    "truncated", results.size() >= MAX_RESULTS
            ));

        } catch (IOException e) {
            logger.error("搜索文件失败：{}", e.getMessage(), e);
            return ToolRegistry.toolError("搜索失败：" + e.getMessage());
        } catch (Exception e) {
            logger.error("搜索文件异常：{}", e.getMessage(), e);
            return ToolRegistry.toolError("系统错误：" + e.getMessage());
        }
    }

    /**
     * 按内容正则搜索文件
     *
     * @param args 参数 Map，包含：
     *             <ul>
     *               <li>pattern（必填）— 正则表达式</li>
     *               <li>path（必填）— 文件或目录路径</li>
     *               <li>file_pattern（可选）— 文件名过滤模式，默认 "*"</li>
     *             </ul>
     * @return JSON 格式的搜索结果
     */
    public static String grepFiles(Map<String, Object> args) {
        String pattern = (String) args.get("pattern");
        String pathStr = (String) args.get("path");
        String filePattern = (String) args.getOrDefault("file_pattern", "*");

        try {
            Path root = Paths.get(pathStr).toAbsolutePath().normalize();

            if (!isPathAllowed(root)) {
                return ToolRegistry.toolError("访问被拒绝：路径在黑名单中 - " + root);
            }

            if (!Files.exists(root)) {
                return ToolRegistry.toolError("路径不存在：" + pathStr);
            }

            Pattern regex = Pattern.compile(pattern);
            PathMatcher fileMatcher = FileSystems.getDefault().getPathMatcher("glob:" + filePattern);
            List<Map<String, Object>> results = new ArrayList<>();

            if (Files.isRegularFile(root)) {
                // 单文件模式
                grepFile(root, regex, results);
            } else if (Files.isDirectory(root)) {
                // 目录遍历模式
                Files.walkFileTree(root, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if (fileMatcher.matches(file.getFileName())) {
                            grepFile(file, regex, results);
                            if (results.size() >= MAX_RESULTS) {
                                return FileVisitResult.TERMINATE;
                            }
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException exc) {
                        logger.debug("无法访问文件：{}", file);
                        return FileVisitResult.CONTINUE;
                    }
                });
            }

            return ToolRegistry.toolResult(Map.of(
                    "pattern", pattern,
                    "path", root.toString(),
                    "results", results,
                    "count", results.size(),
                    "truncated", results.size() >= MAX_RESULTS
            ));

        } catch (IOException e) {
            logger.error("内容搜索失败：{}", e.getMessage(), e);
            return ToolRegistry.toolError("搜索失败：" + e.getMessage());
        } catch (Exception e) {
            logger.error("内容搜索异常：{}", e.getMessage(), e);
            return ToolRegistry.toolError("系统错误：" + e.getMessage());
        }
    }

    /**
     * 在单个文件中搜索匹配行
     *
     * @param file    目标文件
     * @param pattern 正则表达式
     * @param results 结果收集列表
     */
    private static void grepFile(Path file, Pattern pattern, List<Map<String, Object>> results) {
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (pattern.matcher(line).find()) {
                    results.add(Map.of(
                            "file", file.toString(),
                            "line", i + 1,
                            "content", line.trim()
                    ));
                    if (results.size() >= MAX_RESULTS) {
                        return;
                    }
                }
            }
        } catch (IOException e) {
            logger.debug("无法读取文件：{}", file);
        }
    }

    /**
     * 检查路径是否在黑名单中
     *
     * <p>调用前需确保路径已执行 {@code toAbsolutePath().normalize()}
     *
     * @param normalizedPath 已规范化的绝对路径
     * @return true 表示允许访问，false 表示在黑名单中
     */
    private static boolean isPathAllowed(Path normalizedPath) {
        if (normalizedPath == null) {
            return false;
        }
        return PATH_BLACKLIST.stream().noneMatch(normalizedPath::startsWith);
    }

    /**
     * 注册文件操作工具到 ToolRegistry
     *
     * @param registry 工具注册表实例
     */
    public static void register(ToolRegistry registry) {
        // read_file
        registry.register(new ToolEntry.Builder()
                .name("read_file")
                .toolset("file_operations")
                .schema(Map.of(
                        "description", "读取文件内容",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "path", Map.of(
                                                "type", "string",
                                                "description", "文件路径"
                                        ),
                                        "offset", Map.of(
                                                "type", "integer",
                                                "description", "起始行号（从 1 开始）"
                                        ),
                                        "limit", Map.of(
                                                "type", "integer",
                                                "description", "读取行数"
                                        )
                                ),
                                "required", List.of("path")
                        )
                ))
                .handler(FileTool::readFile)
                .emoji("📄")
                .build());

        // write_file
        registry.register(new ToolEntry.Builder()
                .name("write_file")
                .toolset("file_operations")
                .schema(Map.of(
                        "description", "写入文件内容",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "path", Map.of(
                                                "type", "string",
                                                "description", "文件路径"
                                        ),
                                        "content", Map.of(
                                                "type", "string",
                                                "description", "写入内容"
                                        ),
                                        "append", Map.of(
                                                "type", "boolean",
                                                "description", "是否追加模式"
                                        )
                                ),
                                "required", List.of("path", "content")
                        )
                ))
                .handler(FileTool::writeFile)
                .emoji("✏️")
                .build());

        // search_files
        registry.register(new ToolEntry.Builder()
                .name("search_files")
                .toolset("file_operations")
                .schema(Map.of(
                        "description", "按文件名模式搜索",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "pattern", Map.of(
                                                "type", "string",
                                                "description", "文件名 glob 模式（如 *.java）"
                                        ),
                                        "path", Map.of(
                                                "type", "string",
                                                "description", "搜索根目录（默认当前目录）"
                                        )
                                ),
                                "required", List.of("pattern")
                        )
                ))
                .handler(FileTool::searchFiles)
                .emoji("🔍")
                .build());

        // grep_files
        registry.register(new ToolEntry.Builder()
                .name("grep_files")
                .toolset("file_operations")
                .schema(Map.of(
                        "description", "按内容正则搜索",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "pattern", Map.of(
                                                "type", "string",
                                                "description", "正则表达式"
                                        ),
                                        "path", Map.of(
                                                "type", "string",
                                                "description", "文件或目录路径"
                                        ),
                                        "file_pattern", Map.of(
                                                "type", "string",
                                                "description", "文件名过滤模式"
                                        )
                                ),
                                "required", List.of("pattern", "path")
                        )
                ))
                .handler(FileTool::grepFiles)
                .emoji("🔎")
                .build());
    }
}
