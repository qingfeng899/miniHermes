package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.ModelMessage;

import java.util.List;

/**
 * 一次上下文装配的不可变结果。
 *
 * @param messages 本次真正发送给模型的临时消息视图
 * @param checkpoint 装配完成后已提交的 checkpoint 副本；可能为 {@code null}
 * @param compacted 本次是否生成 checkpoint 或省略了旧 completed turn
 * @param estimatedTokens 最终消息视图的估算 token 数
 * @param inputBudget 扣除输出、工具定义和安全余量后的输入预算
 * @see ContextManager#assemble(List, String, List)
 */
public record ContextAssemblyResult(
        List<ModelMessage> messages,
        ContextCheckpoint checkpoint,
        boolean compacted,
        int estimatedTokens,
        int inputBudget) {
}
