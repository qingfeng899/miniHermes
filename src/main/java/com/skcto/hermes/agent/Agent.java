package com.skcto.hermes.agent;

import com.skcto.hermes.bean.ChatCompletionResponse;
import com.skcto.hermes.bean.Message;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.http.ModelClient;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.List;

import static org.slf4j.LoggerFactory.getLogger;

/**
 * 智能体核心类 — 负责单次对话的完整生命周期
 *
 * <h3>主要作用</h3>
 * <ul>
 *   <li>管理对话生命周期 — 创建会话、维护上下文、关闭清理</li>
 *   <li>协调模型调用与工具执行 — 驱动"请求→响应→工具→回传"多轮循环</li>
 *   <li>处理记忆持久化 — 将消息历史与工具轨迹写入本地存储</li>
 *   <li>实现自我学习闭环 — 从会话中提取洞察与技能，更新知识库</li>
 * </ul>
 */
public class Agent {
    private static final Logger logger = getLogger(Agent.class);
    private final HermesConfig config;
    private final ModelClient  modelClient;

    public Agent(HermesConfig config) {
        this.config = config;
        this.modelClient = new ModelClient(config);
    }

    //初始化tool
    private void initializeTools() {
        // 这里可以注册一些默认工具
        // ToolRegistry.getInstance().registerTool(new ToolEntry("search", ...));
    }

    public void run() throws IOException {
        List<ModelMessage> modelMessages = List.of(
                ModelMessage.system("你是一个智能体，负责完成用户的任务请求。"),
                ModelMessage.user("介绍一下你自己")
        );

        ChatCompletionResponse chatCompletionResponse = modelClient.chatCompletion(modelMessages, List.of(), false);
        logger.info("LLM 响应: {}", chatCompletionResponse.getMessage().getContent());
    }
}
