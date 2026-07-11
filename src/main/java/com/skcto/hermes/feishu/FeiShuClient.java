package com.skcto.hermes.feishu;

import com.lark.oapi.Client;
import com.lark.oapi.core.exception.ClientTimeoutException;
import com.lark.oapi.core.exception.ServerTimeoutException;
import com.lark.oapi.core.utils.Jsons;
import com.lark.oapi.service.im.v1.enums.MsgTypeEnum;
import com.lark.oapi.service.im.v1.enums.ReceiveIdTypeEnum;
import com.lark.oapi.service.im.v1.model.CreateMessageReq;
import com.lark.oapi.service.im.v1.model.CreateMessageReqBody;
import com.lark.oapi.service.im.v1.model.CreateMessageResp;
import com.lark.oapi.service.im.v1.model.ext.MessageText;
import com.skcto.hermes.config.HermesConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 飞书消息发送客户端。
 *
 * <p>构造时注入配置并复用 {@link Client} 实例，避免每次发消息都重建连接。</p>
 */
public class FeiShuClient {
    private static final Logger logger = LoggerFactory.getLogger(FeiShuClient.class);

    private final Client client;
    private final String openId;

    public FeiShuClient(HermesConfig config) {
        this.client = Client.newBuilder(config.getFeiShuAppId(), config.getFeiShuSecret()).build();
        this.openId = config.getFeiShuOpenId();
    }

    /**
     * 发送文本消息到配置中指定的默认用户。
     */
    public void sendTextMsg(String msg) {
        sendTextMsg(openId, msg);
    }

    /**
     * 发送文本消息到指定用户。
     *
     * @param receiveId 接收者 open_id
     * @param msg       消息内容（会自动去除换行符和转义双引号以适配飞书 API）
     */
    public void sendTextMsg(String receiveId, String msg) {
        String formatMsg = msg.replaceAll("[\\r\\n]", "").replaceAll("\"", "'");

        CreateMessageReq messageReq = CreateMessageReq.newBuilder()
                .receiveIdType(ReceiveIdTypeEnum.OPEN_ID.getValue())
                .createMessageReqBody(CreateMessageReqBody.newBuilder()
                        .receiveId(receiveId)
                        .msgType(MsgTypeEnum.MSG_TYPE_TEXT.getValue())
                        .content(MessageText.newBuilder()
                                .text(formatMsg)
                                .build()
                        )
                        .build()
                )
                .build();

        try {
            CreateMessageResp resp = client.im().message().create(messageReq);
            if (resp.getCode() != 0) {
                logger.error("飞书消息发送失败 — code:{}, msg:{}, err:{}",
                        resp.getCode(), resp.getMsg(), Jsons.DEFAULT.toJson(resp.getError()));
            }
        } catch (ServerTimeoutException e) {
            logger.error("飞书服务端超时: {}", e.getMessage());
        } catch (ClientTimeoutException e) {
            logger.error("飞书客户端超时: {}", e.getMessage());
        } catch (IllegalArgumentException e) {
            logger.error("飞书参数非法: {}", e.getMessage());
        } catch (Exception e) {
            logger.error("飞书消息发送异常: {}", e.getMessage());
        }
    }
}
