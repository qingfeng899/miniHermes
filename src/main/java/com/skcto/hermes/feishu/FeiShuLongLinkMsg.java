package com.skcto.hermes.feishu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lark.oapi.ws.Client;
import com.lark.oapi.core.utils.Jsons;
import com.lark.oapi.event.EventDispatcher;
import com.lark.oapi.service.im.ImService;
import com.lark.oapi.service.im.v1.model.P2MessageReceiveV1;
import com.skcto.hermes.agent.Agent;
import com.skcto.hermes.config.HermesConfig;

import java.util.Map;

/**
 * 接受消息
 */
public class FeiShuLongLinkMsg {

    public static void main(String[] args) throws Exception {
        HermesConfig config = HermesConfig.load();

//        Agent agent = new Agent(config);

        //构建event
        EventDispatcher event = EventDispatcher.newBuilder("", "")
                .onP2MessageReceiveV1(new ImService.P2MessageReceiveV1Handler() {
                    @Override
                    public void handle(P2MessageReceiveV1 event) throws Exception {
                        String eventJson = Jsons.DEFAULT.toJson(event.getEvent());

                        ObjectMapper objectMapper = new ObjectMapper();

                        //将content转成json对象
                        JsonNode jsonNode = objectMapper.readTree(eventJson);
                        String messageId = jsonNode.get("message").get("message_id").asText();
                        String content = jsonNode.get("message").get("content").asText();

                        Map<String, String> jsonMap = objectMapper.readValue(content, Map.class);
                        String msg = jsonMap.get("text");


                        System.out.println(msg);
                        System.out.println(messageId);
//                        //启动新的线程
//                        new Thread(() -> {
//                            agent.processUserMessage(msg);
//                        }).start();

                    }
                })
                .build();


        // 构建 client Build client
        Client client = new Client.Builder(config.getFeiShuAppId(), config.getFeiShuSecret())
                .eventHandler(event)
                .build();
        // 建立长连接 Establish persistent connection
        client.start();
    }

}
