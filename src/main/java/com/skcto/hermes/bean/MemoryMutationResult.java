package com.skcto.hermes.bean;

import java.util.List;

/**
 * 一次记忆变更的结构化结果。
 *
 * <p>失败结果同样携带当前容量和完整条目快照。容量不足时，Agent 可以据此决定
 * 调用 {@code memory_replace} 合并条目，或调用 {@code memory_delete} 删除过期内容，
 * 而不是依赖存储层静默淘汰记忆。</p>
 *
 * @param success        本次变更是否已经持久化
 * @param status         可供程序判断的业务状态
 * @param category       记忆分类，取值为 {@code memory} 或 {@code user}
 * @param usedChars      结果对应的当前字符占用，包含持久化分隔符
 * @param limitChars     当前分类的字符上限
 * @param currentEntries 变更完成或失败后的完整条目快照
 * @param message        面向 Agent 和日志的说明
 */
public record MemoryMutationResult(
        boolean success,
        MemoryMutationStatus status,
        String category,
        int usedChars,
        int limitChars,
        List<String> currentEntries,
        String message
) {
    public MemoryMutationResult {
        currentEntries = List.copyOf(currentEntries);
    }
}
