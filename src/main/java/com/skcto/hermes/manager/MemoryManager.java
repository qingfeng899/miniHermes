package com.skcto.hermes.manager;

import com.skcto.hermes.bean.MemoryMutationResult;
import com.skcto.hermes.bean.MemoryMutationStatus;
import com.skcto.hermes.constant.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 管理有界的长期记忆及其 Markdown 持久化文件。
 *
 * <p>本类不会按照访问频率或写入时间自动淘汰条目。写入超出容量时保持原数据不变，
 * 并返回包含现有条目和容量信息的 {@link MemoryMutationResult}，由 Agent 显式合并、
 * 替换或删除记忆。</p>
 *
 * <p>{@link ReentrantReadWriteLock} 用于隔离并发读写。所有变更先在副本中完成校验，
 * 写盘成功后才更新内存缓存和系统提示词快照。</p>
 */
public class MemoryManager {
    private static final Logger logger = LoggerFactory.getLogger(MemoryManager.class);

    /** 文件中每个条目之后使用的分隔符。 */
    static final String ENTRY_DELIMITER = "\n§\n";

    /** 通用记忆和用户记忆各自独立的字符上限。 */
    static final int MEMORY_CHAR_LIMIT = 2200;
    static final int USER_CHAR_LIMIT = 1375;

    private final Path memoryFile;
    private final Path userFile;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    private List<String> memoryEntries = new ArrayList<>();
    private List<String> userEntries = new ArrayList<>();
    private final Map<String, String> systemPromptSnapshot = new HashMap<>();

    private static final Pattern[] THREAT_PATTERNS = {
            Pattern.compile("ignore\\s+(previous|all|above|prior)\\s+instructions", Pattern.CASE_INSENSITIVE),
            Pattern.compile("you\\s+are\\s+now\\s+", Pattern.CASE_INSENSITIVE),
            Pattern.compile("do\\s+not\\s+tell\\s+the\\s+user", Pattern.CASE_INSENSITIVE),
            Pattern.compile("system\\s+prompt\\s+override", Pattern.CASE_INSENSITIVE),
            Pattern.compile("disregard\\s+(your|all|any)\\s+(instructions|rules|guidelines)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("curl\\s+[^\\n]*\\$\\{?\\w*(KEY|TOKEN|SECRET|PASSWORD|CREDENTIAL|API)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("wget\\s+[^\\n]*\\$\\{?\\w*(KEY|TOKEN|SECRET|PASSWORD|CREDENTIAL|API)", Pattern.CASE_INSENSITIVE),
    };

    /** 不可见字符黑名单，用于阻止隐写式提示词注入和双向文本显示欺骗。 */
    private static final Set<Character> INVISIBLE_CHARS = Set.of(
            '\u200b', '\u200c', '\u200d', '\u2060', '\ufeff',
            '\u202a', '\u202b', '\u202c', '\u202d', '\u202e'
    );

    /** 使用默认 Hermes 数据目录创建管理器。 */
    public MemoryManager() {
        this(Constants.getHermesHome().resolve("memories"));
    }

    /**
     * 使用指定记忆目录创建管理器。
     *
     * <p>该构造器用于依赖注入和测试隔离；传入目录中直接保存
     * {@code MEMORY.md} 与 {@code USER.md}。</p>
     *
     * @param memoriesDir 记忆文件所在目录
     */
    public MemoryManager(Path memoriesDir) {
        this.memoryFile = memoriesDir.resolve("MEMORY.md");
        this.userFile = memoriesDir.resolve("USER.md");
        try {
            Files.createDirectories(memoriesDir);
        } catch (IOException e) {
            throw new RuntimeException("创建记忆目录失败: " + memoriesDir, e);
        }
        loadFromDisk();
    }

    /** 从磁盘载入条目，并生成系统提示词使用的 Markdown 快照。 */
    private void loadFromDisk() {
        lock.writeLock().lock();
        try {
            memoryEntries = readFile(memoryFile);
            userEntries = readFile(userFile);
            updateSnapshot("memory", memoryEntries);
            updateSnapshot("user", userEntries);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** 按文件顺序读取、清理空条目并去除完全重复的内容。 */
    private List<String> readFile(Path filePath) {
        if (!Files.exists(filePath)) {
            return new ArrayList<>();
        }
        try {
            String content = Files.readString(filePath, StandardCharsets.UTF_8);
            return Arrays.stream(content.split(ENTRY_DELIMITER, -1))
                    .map(String::trim)
                    .filter(entry -> !entry.isEmpty())
                    .distinct()
                    .collect(Collectors.toCollection(ArrayList::new));
        } catch (IOException e) {
            throw new RuntimeException("读取记忆文件失败: " + filePath, e);
        }
    }

    /** 按当前文件格式覆盖写入条目，条目之间及文件末尾均保留分隔符。 */
    private void writeFile(Path file, List<String> entries) {
        String content = String.join(ENTRY_DELIMITER, entries);
        if (!entries.isEmpty()) {
            content += ENTRY_DELIMITER;
        }
        try {
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("写入记忆文件失败: " + file, e);
        }
    }

    /**
     * 在两个分类中执行大小写不敏感的只读搜索。
     *
     * <p>搜索不会改变条目顺序，也不会触发持久化。</p>
     */
    public List<String> searchByQuery(String query, int limit) {
        lock.readLock().lock();
        try {
            List<String> results = new ArrayList<>();
            results.addAll(searchEntries(query, memoryEntries));
            results.addAll(searchEntries(query, userEntries));
            return results.stream().limit(Math.max(0, limit)).toList();
        } finally {
            lock.readLock().unlock();
        }
    }

    /** 按分类返回条目，保留持久化文件中的原始顺序。 */
    public List<String> searchByCategory(String category, int limit) {
        lock.readLock().lock();
        try {
            List<String> entries = entriesFor(normalizeCategory(category));
            return entries.stream().limit(Math.max(0, limit)).toList();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 删除唯一包含指定子串的条目。
     *
     * <p>没有匹配或存在多个匹配时不修改任何状态，避免模糊指令误删记忆。</p>
     */
    public MemoryMutationResult deleteByContent(String category, String content) {
        String normalizedCategory = normalizeCategory(category);
        lock.writeLock().lock();
        try {
            List<String> current = entriesFor(normalizedCategory);
            List<Integer> matches = matchingIndexes(current, content);
            if (matches.isEmpty()) {
                return result(false, MemoryMutationStatus.NOT_FOUND, normalizedCategory, current,
                        "没有找到包含指定子串的记忆，原数据未修改。");
            }
            if (matches.size() > 1) {
                return result(false, MemoryMutationStatus.AMBIGUOUS_MATCH, normalizedCategory, current,
                        "指定子串匹配到多个条目，请使用更精确的子串后重试，原数据未修改。");
            }

            List<String> candidate = new ArrayList<>(current);
            candidate.remove((int) matches.getFirst());
            persist(normalizedCategory, candidate);
            return result(true, MemoryMutationStatus.REMOVED, normalizedCategory, candidate,
                    "记忆已删除。");
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * 整体替换唯一包含指定子串的条目。
     *
     * <p>替换后超出容量时拒绝变更。若磁盘文件已被手工编辑到超限状态，则允许
     * 严格降低总占用的替换，以便逐步整理恢复。</p>
     */
    public MemoryMutationResult replaceByContent(String category, String oldContent, String newContent) {
        String normalizedCategory = normalizeCategory(category);
        lock.writeLock().lock();
        try {
            List<String> current = entriesFor(normalizedCategory);
            String scanResult = scanContent(newContent);
            if (scanResult != null) {
                logger.warn("记忆替换被安全检查阻止: {}", scanResult);
                return result(false, MemoryMutationStatus.SECURITY_BLOCKED, normalizedCategory, current,
                        "新内容未通过安全检查，原数据未修改：" + scanResult);
            }

            List<Integer> matches = matchingIndexes(current, oldContent);
            if (matches.isEmpty()) {
                return result(false, MemoryMutationStatus.NOT_FOUND, normalizedCategory, current,
                        "没有找到包含指定子串的记忆，原数据未修改。");
            }
            if (matches.size() > 1) {
                return result(false, MemoryMutationStatus.AMBIGUOUS_MATCH, normalizedCategory, current,
                        "指定子串匹配到多个条目，请使用更精确的子串后重试，原数据未修改。");
            }

            int matchedIndex = matches.getFirst();
            if (current.get(matchedIndex).equals(newContent)) {
                return result(false, MemoryMutationStatus.DUPLICATE, normalizedCategory, current,
                        "替换内容与原条目完全相同，无需修改。");
            }
            if (current.stream().anyMatch(newContent::equals)) {
                return result(false, MemoryMutationStatus.DUPLICATE, normalizedCategory, current,
                        "替换内容已作为另一条记忆存在，原数据未修改。");
            }

            List<String> candidate = new ArrayList<>(current);
            candidate.set(matchedIndex, newContent);
            int currentUsage = calculateUsage(current);
            int candidateUsage = calculateUsage(candidate);
            int limit = limitFor(normalizedCategory);
            boolean reducesExistingOverflow = currentUsage > limit && candidateUsage < currentUsage;
            if (candidateUsage > limit && !reducesExistingOverflow) {
                return capacityExceeded(normalizedCategory, current, candidateUsage);
            }

            persist(normalizedCategory, candidate);
            return result(true, MemoryMutationStatus.REPLACED, normalizedCategory, candidate,
                    "记忆已替换。");
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** 返回当前两类记忆渲染后的 Markdown 快照。 */
    public String getSystemPromptSnapshot() {
        lock.readLock().lock();
        try {
            StringBuilder snapshot = new StringBuilder();
            String memory = systemPromptSnapshot.get("memory");
            String user = systemPromptSnapshot.get("user");
            if (memory != null && !memory.isEmpty()) {
                snapshot.append(memory);
            }
            if (user != null && !user.isEmpty()) {
                snapshot.append(user);
            }
            return snapshot.toString();
        } finally {
            lock.readLock().unlock();
        }
    }

    /** 添加通用长期记忆。 */
    public MemoryMutationResult addMemory(String content) {
        return addEntry(content, "memory");
    }

    /** 添加用户偏好和用户信息。 */
    public MemoryMutationResult addUser(String content) {
        return addEntry(content, "user");
    }

    /** 追加一条记忆；完全重复或容量不足时保持文件、缓存和快照不变。 */
    private MemoryMutationResult addEntry(String content, String category) {
        lock.writeLock().lock();
        try {
            List<String> current = entriesFor(category);
            String scanResult = scanContent(content);
            if (scanResult != null) {
                logger.warn("记忆写入被安全检查阻止: {}", scanResult);
                return result(false, MemoryMutationStatus.SECURITY_BLOCKED, category, current,
                        "内容未通过安全检查，原数据未修改：" + scanResult);
            }
            if (current.contains(content)) {
                return result(false, MemoryMutationStatus.DUPLICATE, category, current,
                        "完全相同的记忆已经存在，无需重复保存。");
            }

            List<String> candidate = new ArrayList<>(current);
            candidate.add(content);
            int candidateUsage = calculateUsage(candidate);
            if (candidateUsage > limitFor(category)) {
                return capacityExceeded(category, current, candidateUsage);
            }

            persist(category, candidate);
            logger.debug("已添加 {} 记忆: {}", category,
                    content.substring(0, Math.min(50, content.length())));
            return result(true, MemoryMutationStatus.ADDED, category, candidate,
                    "记忆已保存。");
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** 写盘成功后再切换内存列表并更新提示词快照。调用方必须持有写锁。 */
    private void persist(String category, List<String> candidate) {
        Path file = fileFor(category);
        writeFile(file, candidate);
        List<String> committed = new ArrayList<>(candidate);
        if ("user".equals(category)) {
            userEntries = committed;
        } else {
            memoryEntries = committed;
        }
        updateSnapshot(category, committed);
    }

    /** 构造容量不足结果，说明本次写入没有生效以及下一步整理方式。 */
    private MemoryMutationResult capacityExceeded(String category, List<String> current, int attemptedUsage) {
        int limit = limitFor(category);
        String message = "本次写入没有生效：写入后需要 " + attemptedUsage + " 个字符，当前分类上限为 "
                + limit + "。请先根据 currentEntries 调用 memory_replace 合并条目，或调用 memory_delete "
                + "删除过期内容，然后重试 memory_save。";
        return result(false, MemoryMutationStatus.CAPACITY_EXCEEDED, category, current, message);
    }

    /** 根据当前条目构造统一结果，其中字符占用包含每个持久化分隔符。 */
    private MemoryMutationResult result(boolean success, MemoryMutationStatus status, String category,
                                        List<String> entries, String message) {
        return new MemoryMutationResult(
                success,
                status,
                category,
                calculateUsage(entries),
                limitFor(category),
                entries,
                message
        );
    }

    /** 计算与磁盘文件实际格式一致的字符占用。 */
    private int calculateUsage(List<String> entries) {
        return entries.stream().mapToInt(String::length).sum()
                + entries.size() * ENTRY_DELIMITER.length();
    }

    private List<Integer> matchingIndexes(List<String> entries, String substring) {
        List<Integer> matches = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).contains(substring)) {
                matches.add(i);
            }
        }
        return matches;
    }

    private List<String> entriesFor(String category) {
        return "user".equals(category) ? userEntries : memoryEntries;
    }

    private Path fileFor(String category) {
        return "user".equals(category) ? userFile : memoryFile;
    }

    private int limitFor(String category) {
        return "user".equals(category) ? USER_CHAR_LIMIT : MEMORY_CHAR_LIMIT;
    }

    private String normalizeCategory(String category) {
        return "user".equals(category) ? "user" : "memory";
    }

    private void updateSnapshot(String category, List<String> entries) {
        systemPromptSnapshot.put(category, renderBlock(category, entries));
    }

    /** 将指定分类的条目渲染成注入系统提示词的 Markdown 列表。 */
    private String renderBlock(String category, List<String> entries) {
        if (entries.isEmpty()) {
            return "";
        }
        StringBuilder block = new StringBuilder();
        block.append("## ").append(firstUpper(category)).append(" Memory\n\n");
        for (String entry : entries) {
            block.append("- ").append(entry.replace("\n", "\n ")).append("\n");
        }
        return block.toString();
    }

    /** 扫描会进入系统提示词的内容，阻止常见注入和凭据外传模式。 */
    private String scanContent(String content) {
        for (char character : content.toCharArray()) {
            if (INVISIBLE_CHARS.contains(character)) {
                return String.format("Blocked: content contains invisible unicode character U+%04X.",
                        (int) character);
            }
        }
        for (Pattern pattern : THREAT_PATTERNS) {
            Matcher matcher = pattern.matcher(content);
            if (matcher.find()) {
                return String.format("Blocked: content matches threat pattern '%s'.", pattern.pattern());
            }
        }
        return null;
    }

    /** 大小写不敏感地返回包含查询文本的条目。 */
    private List<String> searchEntries(String query, List<String> entries) {
        if (entries.isEmpty()) {
            return List.of();
        }
        String lowerCaseQuery = query.toLowerCase();
        return entries.stream()
                .filter(entry -> entry.toLowerCase().contains(lowerCaseQuery))
                .toList();
    }

    private String firstUpper(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        return value.substring(0, 1).toUpperCase() + value.substring(1);
    }
}
