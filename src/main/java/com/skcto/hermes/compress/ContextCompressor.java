package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ModelMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

public class ContextCompressor {
    private static final Logger logger = LoggerFactory.getLogger(ContextCompressor.class);

    // Token 估算：每个 token 约 4 个字符（粗略估算）
    private static final double CHARS_PER_TOKEN = 4.0;

    private final int maxTokens;
    /**目标 token 阈值: 80% {@link #maxTokens}*/
    private final int targetTokens;

    private final ChatSummarizer summarizer;

    public ContextCompressor(int maxTokens) {
        this.maxTokens = maxTokens;
        this.targetTokens = (int) (maxTokens * 0.8); // 目标的 80% 最大值
        this.summarizer = new ChatSummarizer();
    }

    /**
     * 获取目标 token 阈值（最大值的 80%）
     */
    public int getTargetTokens() {
        return targetTokens;
    }


    /**
     * 机械式压缩
     * <p>
     *
     * </p>
     * @param history
     * @return
     */
    public List<ModelMessage> compress(List<ModelMessage> history) {
        //查看历史对话是否达到目标 token 阈值
        int estimatedTokens = estimateTokens(history);
        if (estimatedTokens <= targetTokens) {
            //如果已满足目标，则返回原始对话
            return history;
        }

        //执行压缩逻辑
        //压缩：系统消息和最近消息，总结中间部分
        List<ModelMessage> compressed = new ArrayList<>();

        List<ModelMessage> systemMessages = new ArrayList<>();
        List<ModelMessage> otherMessages = new ArrayList<>();
        //处理系统和其他消息
        for (ModelMessage message : history) {
            if ("system".equalsIgnoreCase(message.getRole())) {
                systemMessages.add(message);
            } else {
                otherMessages.add(message);
            }
        }

        //系统消息保持不变
        compressed.addAll(systemMessages);

        //估算系统消息，超出阈值便不压缩
        int systemTokens = estimateTokens(systemMessages);
        int availableTokens = targetTokens - systemTokens;
        if (availableTokens <= 0) {
            logger.warn("系统提示词{}超出tokens限制: {}，保留系统消息", systemTokens, targetTokens);
            return compressed;
        }

        List<ModelMessage> recentMessages = extractRecentMessages(otherMessages, availableTokens);
        //压缩剩余消息
        List<ModelMessage> olderMessages = otherMessages.subList(0, otherMessages.size() - recentMessages.size());
        if (!olderMessages.isEmpty()) {
            //机械式压缩
            String summary = summarizer.summarize(olderMessages);
            compressed.add( ModelMessage.assistant("早期对话摘要" + summary));

        }


//        // 滑动窗口内的最近消息原样保留
//        compressed.addAll(recentMessages);

        // 兜底：确保至少有一条 user 消息，否则模型不知道要干嘛

        ModelMessage userQuestion = null;
        for (int i = recentMessages.size() - 1; i >= 0; i--) {
            if ("user".equalsIgnoreCase(recentMessages.get(i).getRole())) {
                userQuestion = recentMessages.get(i);
                break;
            }
        }
        if(userQuestion!=null){
            compressed.add(userQuestion);
        }else {
            logger.error("user还是没加上！！！！");
        }

//        boolean hasUser = recentMessages.stream()
//                .anyMatch(m -> "user".equalsIgnoreCase(m.getRole()));
//        if (!hasUser) {
//            for (int i = otherMessages.size() - 1; i >= 0; i--) {
//                if ("user".equalsIgnoreCase(otherMessages.get(i).getRole())) {
//                    compressed.add(otherMessages.get(i));
//                    break;
//                }
//            }
//        }

        return compressed;
    }

    /**
     * 粗略估算token，不能用于计费（不准确）
     */
    public int estimateTokens(List<ModelMessage> systemMessages) {

        int totalChars = 0;

        for (ModelMessage msg : systemMessages) {
            // 角色
            if (msg.getRole() != null) {
                totalChars += msg.getRole().length();
            }

            //内容
            if (msg.getContent() != null) {
                totalChars += msg.getContent().length();
            }

            //工具调用（assistant 消息携带的 tool_calls）
            if (msg.getToolCalls() != null) {
                for (var toolCall : msg.getToolCalls()) {
                    if (toolCall.getFunction() != null) {
                        if (toolCall.getFunction().getName() != null) {
                            totalChars += toolCall.getFunction().getName().length();
                        }
                        if (toolCall.getFunction().getArguments() != null) {
                            totalChars += toolCall.getFunction().getArguments().length();
                        }
                    }
                }
            }

            //工具结果（tool 消息携带的 tool_call_id）
            if (msg.getToolCallId() != null) {
                totalChars += msg.getToolCallId().length();
            }

            totalChars += 10;//处理额外的token开销  json数据中的{}[],:
        }

        return (int) (totalChars / CHARS_PER_TOKEN);
    }

    /**
     * 提取最近的消息
     * <p>基于<b>滑动窗口</b>实现</p>
     * @param otherMessages 待处理的消息列表
     * @param tokenBudget 预算
     * @return 符合预算的最近的消息
     */
    private List<ModelMessage> extractRecentMessages(List<ModelMessage> otherMessages, int tokenBudget) {
        List<ModelMessage> recent = new ArrayList<>();

        int tokens = 0;
        //遍历从后往前
        for (int i = otherMessages.size() - 1; i >= 0; i--) {
            ModelMessage msg = otherMessages.get(i);
            //估算token
            int msgTokens = estimateTokens(List.of(msg));

            if (tokens + msgTokens > tokenBudget) {
                //超出限制
                break;
            }

            recent.add(0, msg);//添加到前面
            tokens += msgTokens;
        }

        return recent;
    }

}
