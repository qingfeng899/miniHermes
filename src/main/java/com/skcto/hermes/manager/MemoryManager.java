package com.skcto.hermes.manager;

import com.skcto.hermes.constant.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * <h3>记忆管理类</h3>
 * <p>对记忆文件的增删改查</p>
 * <p>利用{@code ReentrantReadWriteLock}保证并发读取效率与线程安全</p>
 * 对外提供空参构造方法
 * <p>创建对象时，从磁盘中读取记忆</p>
 *
 */
public class MemoryManager {
    private static final Logger logger = LoggerFactory.getLogger(MemoryManager.class);

    // 记忆分隔符
    private static final String ENTRY_DELIMITER = "\n§\n";

    // 记忆字符数限制
    private static final int MEMORY_CHAR_LIMIT = 2200;
    private static final int USER_CHAR_LIMIT = 1375;

    // 成员变量（主）
    // 记忆文件的路径
    private final Path memoriesDir;
    private final Path memoryFile;
    private final Path userFile;

    // 读写锁
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    // 记忆缓存
    private List<String> memoryEntries = new ArrayList<>();
    private List<String> userEntries = new ArrayList<>();
    // LRU 访问序：值越大表示越“新”
    private final Map<String, Long> memoryUsageOrder = new HashMap<>();
    private final Map<String, Long> userUsageOrder = new HashMap<>();
    private long usageClock = 0L;

    // markdown快照
    private final Map<String, String> systemPromptSnapshot = new HashMap<>();

    // 防止模型注入
    private static final Pattern[] THREAT_PATTERNS = {
            Pattern.compile("ignore\\s+(previous|all|above|prior)\\s+instructions", Pattern.CASE_INSENSITIVE),
            Pattern.compile("you\\s+are\\s+now\\s+", Pattern.CASE_INSENSITIVE),
            Pattern.compile("do\\s+not\\s+tell\\s+the\\s+user", Pattern.CASE_INSENSITIVE),
            Pattern.compile("system\\s+prompt\\s+override", Pattern.CASE_INSENSITIVE),
            Pattern.compile("disregard\\s+(your|all|any)\\s+(instructions|rules|guidelines)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("curl\\s+[^\\n]*\\$\\{?\\w*(KEY|TOKEN|SECRET|PASSWORD|CREDENTIAL|API)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("wget\\s+[^\\n]*\\$\\{?\\w*(KEY|TOKEN|SECRET|PASSWORD|CREDENTIAL|API)", Pattern.CASE_INSENSITIVE),
    };

    /*
        不可见字符黑名单，专门用来防御 隐写式提示词注入、隐形指令劫持
        有的能强行翻转文字显示顺序，实现视觉欺骗。
        例如："\u202Eevil.exe"
        专门用于：
            伪装文件名
            欺骗用户 & 欺骗大模型
            绕过后缀白名单、路径检测
     */
    private static final Set<Character> INVISIBLE_CHARS = Set.of(
            '\u200b', '\u200c', '\u200d', '\u2060', '\ufeff',
            '\u202a', '\u202b', '\u202c', '\u202d', '\u202e'
    );

    public MemoryManager() {
        this.memoriesDir = Constants.getHermesHome().resolve("memories");
        this.memoryFile = memoriesDir.resolve("MEMORY.md");//利用resolvs函数解析并拼接路径
        this.userFile = memoriesDir.resolve("USER.md");

        //不存在就创建memoriesDir
        try {
            Files.createDirectories(memoriesDir);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        //创建对象时加载记忆
        loadFromDisk();

    }


    /**
     * 从磁盘中加载到内存{@link #systemPromptSnapshot}
     *
     * <p>调用{@link #renderBlock(String, List)}渲染为md，后再加载</p>
     */
    private void loadFromDisk() {
        lock.readLock().lock();
        try {
            //读到内存，读完记忆去重
            memoryEntries = readFile(memoryFile);
            userEntries = readFile(userFile);
            initializeRecencyFromOrder(memoryEntries, memoryUsageOrder);
            initializeRecencyFromOrder(userEntries, userUsageOrder);

            //将记忆转成markdown快照
            systemPromptSnapshot.put("memory", renderBlock("memory", memoryEntries));
            systemPromptSnapshot.put("user", renderBlock("user", userEntries));

        }finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 读取磁盘中的文件
     * <p>初始化时用来把记忆读到内存中的{@code List}中</p>
     * <p>依据分隔符{@value #ENTRY_DELIMITER}分割后的一系列记忆，读到内存中</p>
     * @param filePath
     * @return 去重后的内容,类型为{@code List<String>}
     */
    private List<String> readFile(Path filePath) {
        //先看文件是否存在
        if (!Files.exists(filePath)) {
            return new ArrayList<>();
        }
        
        try {
            String content = Files.readString(filePath, StandardCharsets.UTF_8);

            //按照分隔符分割为多个记忆模块
            String[] splitedContents = content.split(ENTRY_DELIMITER,-1);


            //去重实现
            return Arrays.stream(splitedContents)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .distinct()
                    .collect(Collectors.toList());

        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 真正写入到磁盘的函数
     * <p>{@value #ENTRY_DELIMITER}分割符拼接entries为完整字符串，末尾也加上{@value #ENTRY_DELIMITER}</p>
     * 删掉原文内容地写入
     * @param file 写入的文件的路径
     * @param prunedEntries 每个模块
     */
    private void writeFile(Path file, List<String> prunedEntries) {
        //在模块之间加入分割符
        String entireContent = String.join(ENTRY_DELIMITER, prunedEntries);
        if(!prunedEntries.isEmpty()) {
            entireContent +=  ENTRY_DELIMITER;
        }
        try {
            Files.writeString(file, entireContent, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

    }

    /**
     * 将指定分类下的记忆条目列表渲染为 Markdown 格式的文本块。
     *
     * <p>输出格式为：一个二级标题（如 {@code ## User Memory}），后跟若干无序列表项。
     * 对于包含换行符的多行条目，会将 {@code \n} 替换为 {@code \n }（换行+空格），
     * 利用 Markdown 的惰性续行规则，确保续行仍然属于同一个列表项，
     * 而不会被渲染为独立的正文段落。
     *
     * <p>示例输出：
     * <pre>{@code
     * ## User Memory
     *
     * - 用户偏好暗色终端主题
     * - 主要使用 Java 21 开发
     * - 多行条目：
     *  第一行内容，
     *  第二行内容（仍属于同一列表项）
     * }</pre>
     *
     * @param category 记忆分类名称（如 "user"、"memory"），
     *                 首字母将被大写后用于生成标题
     * @param entries  该分类下的记忆条目列表，每个条目可包含换行符以表达多行内容
     * @return 渲染后的 Markdown 文本；若 {@code entries} 为空，则返回空字符串
     */
    private String renderBlock(String category, List<String> entries) {
        if(entries.isEmpty()) {
            return "";
        }
        //TODO: 扩展，问问大模型能不能直接传递md文件
        //不为空，开始拼接
        StringBuilder sb = new StringBuilder();
        sb.append("## ").append(firstUpper(category)).append(" Memory\n\n");

        for (String entry : entries) {
            //惰性续行规则，确保续行仍然属于同一个列表项
            sb.append("- ").append(entry.replace("\n" ,"\n ")).append("\n");
        }

        return sb.toString();
    }

    /**
     * 查询记忆：在内存按<b>字符串</b>中查找
     * <p>
     *     {@link #searchEntries(String, List)}方法的上游调用者
     * </p>
     * @param query
     * @param limit
     * @return 大小限制性截取的结果
     */
    public List<String> searchByQuery(String query, int limit) {
        lock.writeLock().lock();
        try {
            List<String> memoryHits = searchEntries(query, memoryEntries);
            List<String> userHits = searchEntries(query, userEntries);
            // 命中的条目刷新 LRU，搜索本身是"正在使用"的信号
            memoryHits.forEach(e -> touchEntry(memoryUsageOrder, e));
            userHits.forEach(e -> touchEntry(userUsageOrder, e));

            List<String> all = new ArrayList<>();
            all.addAll(memoryHits);
            all.addAll(userHits);
            return all.stream().limit(limit).toList();
        } finally {
            lock.writeLock().unlock();
        }

    }

    /**
     * 查询记忆：按照{@code category}查找
     *
     * <p>{@link #searchEntries(String, List)}方法的上游调用者</p>
     * @param category user还是memory
     * @param limit
     * @return 记忆entries {@code List<String>}
     */
    public List<String> searchByCategory(String category, int limit) {
        lock.readLock().lock();
        try {

            List<String> result = new ArrayList<>("user".equals(category)
                    ? searchEntries(category,userEntries)
                    : searchEntries(category, memoryEntries));

            return result.stream()
                    .limit(limit)
                    .toList();
        }
        finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 简单的删除记忆
     * <p>内置写锁，将entries同步到磁盘中</p>
     * @param category user/memory类型
     * @param content 删除的内容，{@code contains(contenr)}函数匹配
     * @return 布尔类型变量，ture会同时写入到磁盘
     */
    public boolean deleteByContent(String category,String content) {
        lock.writeLock().lock();
        try {
            List<String> entries = "user".equals(category)?userEntries:memoryEntries;
            Path filePath = "user".equals(category)?userFile:memoryFile;
            Map<String, Long> usageOrder = getUsageOrder(category);
            boolean b = entries.removeIf(entry -> entry.contains(content));
            if (b){
                usageOrder.keySet().removeIf(key -> key.contains(content));
                sortByUsageOrder(entries, usageOrder);
                writeFile(filePath,entries);//同步到磁盘
                // 更新 Markdown 快照
                systemPromptSnapshot.put(category, renderBlock(category, entries));
            }
            return b;
        }finally {
            lock.writeLock().unlock();
        }

    }


    /**
     * <b>修改记忆</b>：
     * 根据内容匹配，替换指定分类下的第一条记忆条目。
     *
     * <p>遍历该分类的所有记忆条目，找到第一个包含 {@code oldContent} 的条目，
     * 将其整体替换为 {@code newContent}，并立即同步到磁盘。
     * 找到匹配项后不再继续遍历，直接返回 {@code true}。
     *
     * <p>使用写锁保证并发安全。
     *
     * @param category   记忆分类，{@code "user"} 表示用户记忆，其他表示通用记忆
     * @param oldContent 用于匹配的旧内容子串（大小写敏感）
     * @param newContent 替换后的新内容（将完整替换原条目，而非局部替换）
     * @return {@code true} 表示找到并替换成功；{@code false} 表示未找到匹配项
     */
    public boolean replaceByContent(String category, String oldContent, String newContent) {
        lock.writeLock().lock();
        try {
            List<String> entries = "user".equals(category) ? userEntries : memoryEntries;
            Path filePath = "user".equals(category) ? userFile : memoryFile;
            Map<String, Long> usageOrder = getUsageOrder(category);
//            //从头到位遍历
//            boolean replaced = false;
//            for (int i = 0; i < entries.size(); i++) {
//                if (entries.get(i).contains(oldContent)) {
//                    entries.set(i, newContent);
//                    replaced = true;
//                }
//            }
//
//            if (replaced) {
//                writeFile(filePath, entries); // 同步到磁盘
//            }
//            return replaced;

            // 找到就替换并返回，不继续遍历
            for (int i = 0; i < entries.size(); i++) {
                if (entries.get(i).contains(oldContent)) {
                    String oldEntry = entries.get(i);
                    entries.set(i, newContent);
                    usageOrder.remove(oldEntry);
                    touchEntry(usageOrder, newContent);
                    sortByUsageOrder(entries, usageOrder);
                    writeFile(filePath, entries);
                    // 更新 Markdown 快照
                    systemPromptSnapshot.put(category, renderBlock(category, entries));
                    return true;  // 找到就替换并返回，不继续遍历
                }
            }
            return false;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * 获取markdown格式的记忆快照
     * <p>提取存储在{@link  #systemPromptSnapshot}中的文本块</p>
     * @return markdown格式字符串
     */
    public String getSystemPromptSnapshot() {
        StringBuilder sb = new StringBuilder();
        String memory = systemPromptSnapshot.get("memory");
        String user = systemPromptSnapshot.get("user");
        if (memory != null && !memory.isEmpty()) {
            sb.append(memory);
        }
        if (user != null && !user.isEmpty()) {
            sb.append(user);
        }
        return sb.toString();
    }

    /**
     * 添加通用记忆
     * <p>本质{@link #addEntry(String, String, int)}的封装 </p>
     *
     */
    public boolean addMemory(String content) {
        return addEntry(content, "memory",MEMORY_CHAR_LIMIT);
    }

    /**
     * 添加用户记忆
     * <p>本质{@link #addEntry(String, String, int)}的封装 </p>
     */
    public boolean addUser(String content) {
        return addEntry(content,"user",USER_CHAR_LIMIT);
    }

    /**
     * 添加记忆到磁盘
     * <p>包括：</p>
     * <ul>
     *     <li>安全扫描</li>
     *     <li>删除重复记忆，相似记忆</li>
     *     <li>{@code user/memoryEntries}添加新的记忆</li>
     *     <li>使用了{@code writeLock 写锁}保证线程安全</li>
     * </ul>
     * <p>底层调用{@link #writeFile(Path, List)}写入磁盘</p>
     * @param content 内容
     * @param category 范围user/memory
     * @param charLimit 最大字符数限制
     * @return 成功true反之false
     */
    private boolean addEntry(String content, String category, int charLimit) {
        String scanResult = scanContent(content);
        if (scanResult != null) {
            logger.warn("Blocked memory entry: {}", scanResult);
            return false;
        }

        lock.writeLock().lock();
        try {
            List<String> entries = "user".equals(category) ? userEntries : memoryEntries;
            Path file = "user".equals(category) ? userFile : memoryFile;
            Map<String, Long> usageOrder = getUsageOrder(category);

            // 删除相似的记忆项
            List<String> removedSimilar = entries.stream()
                    .filter(e -> isSimilar(e, content))
                    .toList();
            entries.removeAll(removedSimilar);
            removedSimilar.forEach(usageOrder::remove);

            // 添加新的记忆项
            entries.add(content);
            touchEntry(usageOrder, content);

            // 确保不超出字符限制
            List<String> pruned = pruneEntries(entries, usageOrder, charLimit);

            if ("user".equals(category)) {
                userEntries = pruned;
            } else {
                memoryEntries = pruned;
            }

            // 按 LRU 顺序排序后持久化，保证重启后淘汰顺序延续
            sortByUsageOrder(pruned, usageOrder);
            writeFile(file, pruned);

            // 更新 Markdown 快照
            systemPromptSnapshot.put(category, renderBlock(category, pruned));

            logger.debug("添加 {} entry内容: {}", category,
                    content.substring(0, Math.min(50, content.length())));
            return true;

        } finally {
            lock.writeLock().unlock();
        }
    }


    /**
     * 根据<b>总字符数</b>限制裁剪记忆条目列表
     * <p>按 LRU 删除最近最少使用的条目，直到总字符数不超过限制</p>
     *
     * @param entries
     * @param usageOrder 条目最近使用序（值越小越旧）
     * @param charLimit
     * @return 裁剪后的记忆条目列表
     */
    private List<String> pruneEntries(List<String> entries, Map<String, Long> usageOrder, int charLimit) {
        int sumChars = entries.stream().mapToInt(String::length).sum();
        if (sumChars <= charLimit) {
            return entries;
        }else {
            // 超过限制，按 LRU 删除最旧访问项，直到总字符数不超过限制
            List<String> pruned = new ArrayList<>(entries);
            while (sumChars > charLimit && !pruned.isEmpty()) {
                int lruIndex = 0;
                long minUsage = Long.MAX_VALUE;
                for (int i = 0; i < pruned.size(); i++) {
                    String candidate = pruned.get(i);
                    long usage = usageOrder.getOrDefault(candidate, Long.MIN_VALUE);
                    if (usage < minUsage) {
                        minUsage = usage;
                        lruIndex = i;
                    }
                }
                String removed = pruned.remove(lruIndex);
                usageOrder.remove(removed);
                sumChars -= removed.length();
            }
            return pruned;
        }
    }

    private Map<String, Long> getUsageOrder(String category) {
        return "user".equals(category) ? userUsageOrder : memoryUsageOrder;
    }

    private void touchEntry(Map<String, Long> usageOrder, String entry) {
        usageOrder.put(entry, ++usageClock);
    }

    private void initializeRecencyFromOrder(List<String> entries, Map<String, Long> usageOrder) {
        usageOrder.clear();
        for (String entry : entries) {
            touchEntry(usageOrder, entry);
        }
    }

    private void sortByUsageOrder(List<String> entries, Map<String, Long> usageOrder) {
        entries.sort(Comparator.comparingLong(
                e -> usageOrder.getOrDefault(e, Long.MIN_VALUE)));
    }

    /**
     * 安全扫描
     * <p>依据黑名单{@link #INVISIBLE_CHARS}和{@link #THREAT_PATTERNS}进行<b>逐字符</b>匹配和<b>正则表达式</b>匹配</p>
     */
    private String scanContent(String content) {
        // Check invisible unicode characters
        for (char c : content.toCharArray()) {
            if (INVISIBLE_CHARS.contains(c)) {
                return String.format("Blocked: content contains invisible unicode character U+%04X (possible injection).", (int) c);
            }
        }

        // Check threat patterns
        for (Pattern pattern : THREAT_PATTERNS) {
            Matcher matcher = pattern.matcher(content);
            if (matcher.find()) {
                return String.format("Blocked: content matches threat pattern '%s'. Memory entries are injected into the system prompt and must not contain injection or exfiltration payloads.", pattern.pattern());
            }
        }

        return null;
    }

    /**
     * 大小写不敏感地查找
     * <p>查找含有query的entires，直接使用的{@code  contains(String)}方法</p>
     * @param query 要查找的字符串
     * @param entries memoryEntries或userEntries等记忆模块
     * @return 含有query的entries列表
     */
    private List<String> searchEntries(String query, List<String> entries) {
        if(entries.isEmpty()) {
            return new ArrayList<>();
        }
        String queryLowerCase = query.toLowerCase();

        //entries是否含有query字符串
        return entries.stream()
                .filter(e -> e.toLowerCase().contains(queryLowerCase))
                .toList();
    }

    /**
     * 判断是否相似
     */
    private boolean isSimilar(String a, String b) {
        // 简单的相似性检查
        if (a.equalsIgnoreCase(b)) return true;
        if (a.length() > 20 && b.length() > 20) {
            return a.substring(0, 20).equalsIgnoreCase(b.substring(0, 20));
        }
        return false;
    }

    /**
     * 首字母大写
     * @param str
     * @return
     */
    private String firstUpper(String str) {
        if(str == null || str.isEmpty()) {
            return str;
        }
        return str.substring(0, 1).toUpperCase() + str.substring(1);
    }


}
