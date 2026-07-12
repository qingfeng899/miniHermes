package com.skcto.hermes.compress;

import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.http.ModelClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * CompressionService 是一个基于 LLM 的智能上下文压缩服务，提供高质量的对话历史压缩能力。
 */
public class CompressionService {
    private static final Logger logger = LoggerFactory.getLogger(CompressionService.class);

    private final ModelClient modelClient;

    public CompressionService(HermesConfig config) {
        this.modelClient = new ModelClient(config);
    }

    /**
     * 检查是否需要压缩。
     */
    public boolean needsCompression(int tokenCount) {
        return tokenCount > 4000;
    }

    /**
     * 压缩对话历史。
     * <p>调用大模型服务进行压缩</p>
     * @param conversation 字符串文本
     * @return 大模型返回压缩后的文本
     */
    public String compress(String conversation) throws Exception {

        logger.info("正在压缩对话...");
        String prompt = buildCompressionPrompt(conversation);
        String response = modelClient.callExtractionModel(prompt, 4000, 0.7);

        return response;
    }

    /**
     * 总结一段对话内容。
     */
    public String summarize(String text) throws Exception {
        String prompt = "总结以下对话，保留关键事实和决策：\n\n" + text;
        return compress(prompt);
    }


    private String buildCompressionPrompt(String conversation) {
        return """
                压缩以下对话历史，同时保留用户的最后一条问题，以能继续对话：
                - 关键事实和重要信息
                - 做出的重要决策
                - 行动项和待办事项
                - 用户偏好
                
                移除：
                - 冗余的对话交换
                - 填充内容
                - 已完成的任务
                
                格式化为简洁的摘要。
                
                对话内容：
                """ + conversation;
    }



}
