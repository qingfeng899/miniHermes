package com.skcto.hermes;

import com.skcto.hermes.config.HermesConfig;
import com.skcto.hermes.http.ModelClient;
import picocli.CommandLine;

import java.util.concurrent.Callable;

@CommandLine.Command(name = "chat-commend",
        mixinStandardHelpOptions = true, version = "0.1.0",
        description = "Chat Commend - 聊天用命令行类"
)
public class ChatCommend implements Callable<Integer> {
    @Override
    public Integer call(){
        try {
            //配置
            HermesConfig hermesConfig = HermesConfig.load();
            ModelClient client = new ModelClient(hermesConfig);


            return 0;
        } catch (Exception e) {
            System.err.println(STR."Failed to start chat: \{e.getMessage()}");
            return 1;
        }
    }

}
