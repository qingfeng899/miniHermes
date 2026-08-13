package com.skcto.hermes.compress;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.ModelMessage;

import java.util.List;
import java.util.Map;

/**
 * <h2>基于字符数的 Token 估算器</h2>
 *
 * <p>当模型厂商没有提供本地 tokenizer 时，使用序列化后的字符数进行保守估算。
 * 当前按约 {@value #CHARS_PER_TOKEN} 个字符折算为一个 token，并为每条消息增加固定协议开销。</p>
 *
 * <p>该类是包内默认的 {@link TokenEstimator} 实现，由 {@link ContextManager} 用于计算输入预算、
 * 压缩触发阈值和最终请求大小。估算值只用于上下文管理，不可用于计费。</p>
 *
 * @see TokenEstimator
 * @see ContextManager
 */
final class CharacterTokenEstimator implements TokenEstimator {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final double CHARS_PER_TOKEN = 3.2;

    /**
     * 估算完整消息列表的 token 数，包含 role、content、tool_calls 等序列化字段。
     *
     * @param messages 待估算的模型协议消息
     * @return 保守估算的 token 数
     */
    @Override
    public int estimateMessages(List<ModelMessage> messages) {
        int total = 0;
        for (ModelMessage message : messages) {
            try {
                total += estimateText(MAPPER.writeValueAsString(message.toJsonNode())) + 4;
            } catch (Exception e) {
                total += estimateText(String.valueOf(message.getContent())) + 8;
            }
        }
        return total;
    }

    /**
     * 估算普通文本的 token 数。
     *
     * @param text 文本；空值按 0 处理
     * @return 估算 token 数
     */
    @Override
    public int estimateText(String text) {
        if (text == null || text.isEmpty()) return 0;
        return Math.max(1, (int) Math.ceil(text.length() / CHARS_PER_TOKEN));
    }

    /**
     * 估算工具定义 JSON 占用的 token 数。
     *
     * @param toolDefinitions OpenAI function calling 格式的工具定义
     * @return 工具定义的估算 token 数
     */
    @Override
    public int estimateTools(List<Map<String, Object>> toolDefinitions) {
        if (toolDefinitions == null || toolDefinitions.isEmpty()) return 0;
        try {
            return estimateText(MAPPER.writeValueAsString(toolDefinitions));
        } catch (Exception e) {
            return estimateText(toolDefinitions.toString());
        }
    }
}
