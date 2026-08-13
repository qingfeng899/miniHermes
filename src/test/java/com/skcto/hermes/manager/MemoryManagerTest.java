package com.skcto.hermes.manager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryManagerTest {

    private String originalUserHome;
    private Path tempUserHome;

    @BeforeEach
    void setUp() throws IOException {
        originalUserHome = System.getProperty("user.home");
        tempUserHome = Files.createTempDirectory("sk-hermes-memory-test-");
        System.setProperty("user.home", tempUserHome.toString());
    }

    @AfterEach
    void tearDown() throws IOException {
        if (originalUserHome != null) {
            System.setProperty("user.home", originalUserHome);
        }
        if (tempUserHome != null && Files.exists(tempUserHome)) {
            try (var walk = Files.walk(tempUserHome)) {
                walk.sorted(Comparator.reverseOrder())
                        .forEach(path -> {
                            try {
                                Files.deleteIfExists(path);
                            } catch (IOException ignored) {
                            }
                        });
            }
        }
    }

    @Test
    @DisplayName("memory 超限时按 LRU 淘汰，replace 会刷新最近使用")
    void shouldEvictLeastRecentlyUsedForMemoryCategory() {
        MemoryManager manager = new MemoryManager();

        String a = fixedLen("A-", 800);
        String b = fixedLen("B-", 800);
        String c = fixedLen("C-", 800);
        String a2 = fixedLen("A2-", 800);

        assertTrue(manager.addMemory(a));
        assertTrue(manager.addMemory(b));
        assertTrue(manager.replaceByContent("memory", "A-", a2)); // 刷新 A 的最近使用
        assertTrue(manager.addMemory(c)); // 触发 2200 限制下的淘汰

        List<String> all = manager.searchByQuery("-", 10);
        assertTrue(all.stream().anyMatch(s -> s.startsWith("A2-")));
        assertTrue(all.stream().anyMatch(s -> s.startsWith("C-")));
        assertFalse(all.stream().anyMatch(s -> s.startsWith("B-")));
    }

    @Test
    @DisplayName("user 与 memory 独立淘汰，user 超限不影响 memory")
    void shouldEvictIndependentlyBetweenUserAndMemory() {
        MemoryManager manager = new MemoryManager();

        String m1 = fixedLen("M1-", 700);
        String m2 = fixedLen("M2-", 700);
        assertTrue(manager.addMemory(m1));
        assertTrue(manager.addMemory(m2));

        String u1 = fixedLen("U1-", 500);
        String u2 = fixedLen("U2-", 500);
        String u3 = fixedLen("U3-", 500);
        String u1new = fixedLen("U1N-", 500);

        assertTrue(manager.addUser(u1));
        assertTrue(manager.addUser(u2));
        assertTrue(manager.replaceByContent("user", "U1-", u1new)); // 刷新 U1
        assertTrue(manager.addUser(u3)); // 触发 1375 限制下的淘汰，应该淘汰 U2

        List<String> all = manager.searchByQuery("-", 20);
        assertTrue(all.stream().anyMatch(s -> s.startsWith("U1N-")));
        assertTrue(all.stream().anyMatch(s -> s.startsWith("U3-")));
        assertFalse(all.stream().anyMatch(s -> s.startsWith("U2-")));

        // user 超限不会影响 memory 分类
        assertTrue(all.stream().anyMatch(s -> s.startsWith("M1-")));
        assertTrue(all.stream().anyMatch(s -> s.startsWith("M2-")));
    }

    @Test
    @DisplayName("重启后文件按 LRU 顺序排列，淘汰行为与重启前一致")
    void shouldPreserveLruOrderAfterRestart() {
        String a = fixedLen("A-", 800);
        String b = fixedLen("B-", 800);
        String aNew = fixedLen("AN-", 800);
        String c = fixedLen("C-", 800);

        // 第一轮：写入 A、B，replace A → AN（刷新为最新），重启前 B 是最旧的
        MemoryManager m1 = new MemoryManager();
        assertTrue(m1.addMemory(a));
        assertTrue(m1.addMemory(b));
        assertTrue(m1.replaceByContent("memory", "A-", aNew));

        // 模拟重启：新建 MemoryManager，从磁盘重新加载
        MemoryManager m2 = new MemoryManager();
        // 写入 C 触发淘汰，应该淘汰重启前最旧的 B
        assertTrue(m2.addMemory(c));

        List<String> all = m2.searchByQuery("-", 10);
        assertTrue(all.stream().anyMatch(s -> s.startsWith("AN-")));
        assertTrue(all.stream().anyMatch(s -> s.startsWith("C-")));
        assertFalse(all.stream().anyMatch(s -> s.startsWith("B-")));
    }

    @Test
    @DisplayName("memory_search 命中刷新 LRU，被搜索过的条目不会被淘汰")
    void shouldRefreshLruOnSearchHit() {
        MemoryManager manager = new MemoryManager();

        String a = fixedLen("A-", 800);
        String b = fixedLen("B-", 800);
        String c = fixedLen("C-", 800);

        assertTrue(manager.addMemory(a));
        assertTrue(manager.addMemory(b));
        // 搜索 A，命中刷新 A 的 LRU
        manager.searchByQuery("A-", 10);
        // 写入 C 触发淘汰，B（没被搜过）应该先于 A 被淘汰
        assertTrue(manager.addMemory(c));

        List<String> all = manager.searchByQuery("-", 10);
        assertTrue(all.stream().anyMatch(s -> s.startsWith("A-")));
        assertTrue(all.stream().anyMatch(s -> s.startsWith("C-")));
        assertFalse(all.stream().anyMatch(s -> s.startsWith("B-")));
    }

    private static String fixedLen(String prefix, int targetLen) {
        if (prefix.length() >= targetLen) {
            return prefix;
        }
        return prefix + "x".repeat(targetLen - prefix.length());
    }
}
