package com.skcto.hermes.config;

import com.skcto.hermes.feishu.FeiShuClient;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class HermesConfigTest {

    /**
     * 测试 load() 能成功加载配置
     */
    @Test
    @Order(1)
    @DisplayName("load() - 成功加载配置")
    void testLoad_success() throws IOException {
        HermesConfig config = HermesConfig.load();
        assertNotNull(config, "load() 不应返回 null");
    }

    //@Test
//    void testFeishuSend() throws IOException {
//        HermesConfig config = HermesConfig.load();
//        FeiShuClient feiShuClient = new FeiShuClient();
//        feiShuClient.sendTextMsg(config,"hello world");
//    }
}
