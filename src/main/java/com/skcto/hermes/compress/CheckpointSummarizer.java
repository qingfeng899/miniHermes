package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.ModelMessage;

import java.util.List;

/**
 * <h2>Checkpoint 摘要策略</h2>
 *
 * <p>定义“如何把旧 checkpoint 与新进入压缩范围的完整消息合并成候选 checkpoint”。
 * {@link ContextManager} 只依赖该接口，因此测试可以使用本地假实现，生产环境则使用
 * {@link CompressionService} 调用 LLM。</p>
 *
 * <p>接口与实现保持分离是有价值的：摘要涉及外部模型调用，必须支持测试替身、
 * 失败模拟以及未来切换本地摘要器。</p>
 *
 * @see CompressionService
 * @see ContextManager
 */
@FunctionalInterface
public interface CheckpointSummarizer {

    /**
     * 生成结构化 checkpoint 候选。
     *
     * <p><b>核心扩展方法：</b>{@link ContextManager} 在超过触发阈值时调用。</p>
     *
     * @param previous 之前已提交的 checkpoint；首次压缩时为 {@code null}
     * @param newlyCoveredMessages 新进入压缩范围的已完成 turn 消息副本
     * @param coveredThroughMessageId 本次候选覆盖到的最后消息 ID
     * @param sourceDigest 源消息指纹摘要，用于提交前校验
     * @return 尚未提交的 checkpoint 候选
     * @throws Exception 摘要模型调用或解析失败
     */
    ContextCheckpoint summarize(
            ContextCheckpoint previous,
            List<ModelMessage> newlyCoveredMessages,
            String coveredThroughMessageId,
            String sourceDigest) throws Exception;
}
