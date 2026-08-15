package com.skcto.hermes.bean;

/**
 * 记忆变更的业务状态。
 *
 * <p>状态与 {@link MemoryMutationResult#success()} 配合使用，使工具调用方能够区分
 * 容量不足、安全拦截和匹配失败，而不必解析自然语言错误信息。</p>
 */
public enum MemoryMutationStatus {
    ADDED,
    REPLACED,
    REMOVED,
    DUPLICATE,
    CAPACITY_EXCEEDED,
    SECURITY_BLOCKED,
    NOT_FOUND,
    AMBIGUOUS_MATCH
}
