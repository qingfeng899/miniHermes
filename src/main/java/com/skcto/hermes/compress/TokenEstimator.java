package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ModelMessage;

import java.util.List;
import java.util.Map;

/**
 * <h2>Token 估算策略</h2>
 *
 * <p>隔离模型 token 计算方式，使 {@link ContextManager} 不依赖某个厂商 tokenizer。
 * 当前生产实现是 {@link CharacterTokenEstimator}；未来可替换为模型专用 tokenizer
 * 或使用服务商 usage 数据校准的实现。</p>
 *
 * <p>接口与实现应继续分离，因为不同模型的分词规则不同，且测试需要注入可预测的估算器。</p>
 */
public interface TokenEstimator {

    /**
     * 估算模型协议消息占用。
     *
     * <p><b>核心策略方法：</b>{@link ContextManager#assemble(List, String, List)}
     * 使用该值判断是否触发 checkpoint，以及最终请求是否超过硬预算。</p>
     *
     * @param messages 模型协议消息
     * @return 估算 token 数
     */
    int estimateMessages(List<ModelMessage> messages);

    /**
     * 估算普通文本占用，主要用于 checkpoint 本身的大小记录。
     *
     * @param text 普通文本
     * @return 估算 token 数
     */
    int estimateText(String text);

    /**
     * 估算工具定义占用；该部分会在计算消息输入预算前预先扣除。
     *
     * @param toolDefinitions 工具定义
     * @return 工具定义的估算 token 数
     */
    int estimateTools(List<Map<String, Object>> toolDefinitions);
}
