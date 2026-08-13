package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ModelMessage;

import java.util.ArrayList;
import java.util.List;

/**
 * <h2>旧版列表压缩器</h2>
 *
 * <p>保留该类仅用于兼容历史调用。它通过本地 {@link ChatSummarizer} 摘录旧消息，
 * 再保留最近窗口；当前 {@link com.skcto.hermes.agent.Agent} 已改用 {@link ContextManager}，
 * 不再通过压缩结果覆盖权威 transcript。</p>
 *
 * <p><b>新代码禁止依赖该类。</b>后续确认无外部调用后，可与 {@link ChatSummarizer} 一起删除。</p>
 *
 * @deprecated 使用 {@link ContextManager} 装配非破坏性模型请求上下文
 */
@Deprecated(since = "1.0", forRemoval = false)
public class ContextCompressor {
    private final int targetTokens;
    private final TokenEstimator estimator = new CharacterTokenEstimator();
    private final ChatSummarizer summarizer = new ChatSummarizer();

    /**
     * @param maxTokens 旧版最大 token 参数，仅用于计算 80% 目标值
     * @deprecated 使用 {@link ContextManager#ContextManager(com.skcto.hermes.config.HermesConfig, CheckpointSummarizer)}
     */
    @Deprecated(since = "1.0", forRemoval = false)
    public ContextCompressor(int maxTokens) {
        this.targetTokens = Math.max(1, (int) (maxTokens * 0.8));
    }

    /**
     * @return 旧版压缩目标 token 数
     * @deprecated 仅为历史调用兼容
     */
    @Deprecated(since = "1.0", forRemoval = false)
    public int getTargetTokens() {
        return targetTokens;
    }

    /**
     * 对历史列表执行非破坏性的旧版压缩。
     *
     * <p><b>Legacy 核心方法：</b>返回消息副本，不修改传入列表及其中的消息。</p>
     *
     * @param history 历史消息
     * @return system 消息、旧消息摘要和最近消息组成的新列表
     * @deprecated 使用 {@link ContextManager#assemble(List, String, List)}
     */
    @Deprecated(since = "1.0", forRemoval = false)
    public List<ModelMessage> compress(List<ModelMessage> history) {
        if (estimateTokens(history) <= targetTokens) return copy(history);
        List<ModelMessage> systems = new ArrayList<>();
        List<ModelMessage> others = new ArrayList<>();
        for (ModelMessage message : history) {
            if ("system".equalsIgnoreCase(message.getRole())) systems.add(message.copy());
            else others.add(message.copy());
        }
        int available = Math.max(1, targetTokens - estimateTokens(systems));
        List<ModelMessage> recent = extractRecentMessages(others, Math.max(1, available / 2));
        int olderCount = others.size() - recent.size();
        List<ModelMessage> result = new ArrayList<>(systems);
        if (olderCount > 0) {
            result.add(ModelMessage.system("<legacy_conversation_summary>\n"
                    + summarizer.summarize(others.subList(0, olderCount))
                    + "\n</legacy_conversation_summary>"));
        }
        result.addAll(copy(recent));
        return result;
    }

    /**
     * @param messages 待估算消息
     * @return 旧版字符估算 token 数
     * @deprecated 使用注入到 {@link ContextManager} 的 {@link TokenEstimator}
     */
    @Deprecated(since = "1.0", forRemoval = false)
    public int estimateTokens(List<ModelMessage> messages) {
        return estimator.estimateMessages(messages);
    }

    private List<ModelMessage> extractRecentMessages(List<ModelMessage> messages, int budget) {
        List<ModelMessage> recent = new ArrayList<>();
        int tokens = 0;
        for (int i = messages.size() - 1; i >= 0; i--) {
            ModelMessage message = messages.get(i);
            int next = estimator.estimateMessages(List.of(message));
            if (!recent.isEmpty() && tokens + next > budget) break;
            recent.add(0, message.copy());
            tokens += next;
        }
        return recent;
    }

    private List<ModelMessage> copy(List<ModelMessage> messages) {
        List<ModelMessage> result = new ArrayList<>();
        for (ModelMessage message : messages) result.add(message.copy());
        return result;
    }
}
