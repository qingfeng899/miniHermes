package com.skcto.hermes.commend;

import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.feishu.FeishuAgent;
import picocli.CommandLine;

import java.util.concurrent.Callable;

@CommandLine.Command(name = "feishu",
        mixinStandardHelpOptions = true, version = "0.1.0",
        description = "启动飞书消息监听模式，通过飞书与 Hermes Agent 对话"
)
public class FeishuCommend implements Callable<Integer> {
    @Override
    public Integer call() {
        try {
            HermesConfig config = HermesConfig.load();
            FeishuAgent feishuAgent = new FeishuAgent(config);
            feishuAgent.start();
            return 0;
        } catch (Exception e) {
            System.err.println("Failed to start feishu mode: " + e.getMessage());
            return 1;
        }
    }
}
