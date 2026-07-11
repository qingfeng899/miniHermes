package com.skcto.hermes.feishu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lark.oapi.core.utils.Jsons;
import com.lark.oapi.event.EventDispatcher;
import com.lark.oapi.service.im.ImService;
import com.lark.oapi.service.im.v1.model.P2MessageReceiveV1;
import com.lark.oapi.ws.Client;
import com.skcto.hermes.agent.Agent;
import com.skcto.hermes.config.HermesConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 飞书平台适配器。
 *
 * <p>桥接飞书 WebSocket 长连接 → Agent 对话引擎 → 飞书消息发送。
 * 每个飞书用户独立一个 Agent 实例，会话互不干扰。</p>
 *
 * <h3>使用方式</h3>
 * <pre>{@code
 *   HermesConfig config = HermesConfig.load();
 *   FeishuAgent agent = new FeishuAgent(config);
 *   agent.start();  // 阻塞，直到连接断开
 * }</pre>
 */
public class FeishuAgent {
    private static final Logger logger = LoggerFactory.getLogger(FeishuAgent.class);
    private static final ObjectMapper objectMapper = new ObjectMapper();

    private final HermesConfig config;
    private final FeiShuClient feiShuClient;
    /**一个open_id对应一个agent*/
    private final Map<String, Agent> userAgents = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public FeishuAgent(HermesConfig config) {
        this.config = config;
        this.feiShuClient = new FeiShuClient(config);
    }

    /**
     * 启动飞书长连接监听，阻塞当前线程直到连接断开。
     */
    public void start() throws Exception {
        EventDispatcher event = EventDispatcher.newBuilder("", "")
                .onP2MessageReceiveV1(new ImService.P2MessageReceiveV1Handler() {
                    @Override
                    public void handle(P2MessageReceiveV1 event) {
                        executor.submit(() -> handleMessage(event));
                    }
                })
                .build();

        Client client = new Client.Builder(
                config.getFeiShuAppId(), config.getFeiShuSecret())
                .eventHandler(event)
                .build();

        logger.info("飞书长连接已启动，等待消息...");
        client.start();
    }

    private void handleMessage(P2MessageReceiveV1 event) {
        try {
            String eventJson = Jsons.DEFAULT.toJson(event.getEvent());
            JsonNode jsonNode = objectMapper.readTree(eventJson);

            // 解析消息内容
            JsonNode messageNode = jsonNode.get("message");
            if (messageNode == null) return;

            String messageType = messageNode.get("message_type").asText();
            if (!"text".equals(messageType)) return; // 只处理文本消息

            String content = messageNode.get("content").asText();
            Map<String, String> textMap = objectMapper.readValue(content, Map.class);
            String msg = textMap.get("text");
            if (msg == null || msg.isEmpty()) return;

            // 解析发送者 open_id
            JsonNode sender = jsonNode.get("sender");
            String openId = null;
            if (sender != null && sender.has("sender_id")) {
                openId = sender.get("sender_id").get("open_id").asText();
            }
            if (openId == null || openId.isEmpty()) return;

            logger.info("收到飞书消息 — from:{}, msg:{}", openId, msg);

            // 获取或创建该用户的 Agent
            Agent agent = userAgents.computeIfAbsent(openId, this::createUserAgent);

            // 调用对话引擎
            String reply = agent.processUserMessage(msg);

            // 发送回复到对应发送者
            if (reply != null && !reply.isEmpty()) {
                feiShuClient.sendTextMsg(openId, reply);
            } else {
                feiShuClient.sendTextMsg(openId, "处理超时，请重试。");
            }

        } catch (Exception e) {
            logger.error("处理飞书消息失败", e);
        }
    }

    public static void main(String[] args) throws Exception {
        HermesConfig config = HermesConfig.load();
        FeishuAgent agent = new FeishuAgent(config);
        agent.start();
    }

    private Agent createUserAgent(String openId) {
        Agent agent = new Agent(config);
        agent.setPlatform("feishu");
        agent.setSessionId("feishu_" + Long.toString(System.currentTimeMillis(), 36)
                + Long.toString(ThreadLocalRandom.current().nextLong(36 * 36), 36));
        logger.info("为飞书用户创建 Agent — openId:{}, sessionId:feishu_{}", openId, openId);
        return agent;
    }
}
