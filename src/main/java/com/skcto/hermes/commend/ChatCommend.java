package com.skcto.hermes.commend;

import com.skcto.hermes.agent.Agent;
import com.skcto.hermes.config.HermesConfig;
import picocli.CommandLine;

import java.util.concurrent.Callable;

/**
 * CLI 聊天子命令。
 *
 * <p>未指定 {@code --resume} 时创建新 Session；指定后调用严格恢复入口，目标不存在或
 * 损坏时直接返回非零退出码，不会用同一 ID 偷偷创建空会话。</p>
 */
@CommandLine.Command(name = "chat-commend",
        mixinStandardHelpOptions = true, version = "0.1.0",
        description = "Chat Commend - 聊天用命令行类"
)
public class ChatCommend implements Callable<Integer> {
    @CommandLine.Option(
            names = "--resume",
            paramLabel = "<session-id>",
            description = "Resume an existing conversation session by ID")
    private String resumeSessionId;

    /**
     * 加载配置、选择新建或恢复模式，打印 Session ID 后进入交互循环。
     *
     * @return 正常结束返回 {@code 0}，启动或恢复失败返回 {@code 1}
     */
    @Override
    public Integer call(){
        try {
            HermesConfig hermesConfig = loadConfig();
            Agent agent = resumeSessionId == null
                    ? createNewAgent(hermesConfig)
                    : resumeAgent(hermesConfig, resumeSessionId);
            System.out.println("Session ID: " + agent.getSessionId());
            runAgent(agent);

            return 0;
        } catch (Exception e) {
            System.err.println(STR."Failed to start chat: \{e.getMessage()}");
            return 1;
        }
    }

    /** 测试替换点：加载 Hermes 运行配置。 */
    protected HermesConfig loadConfig() throws Exception {
        return HermesConfig.load();
    }

    /** 测试替换点：创建绑定新 Session 的 Agent。 */
    protected Agent createNewAgent(HermesConfig config) {
        return Agent.startNew(config);
    }

    /** 测试替换点：严格恢复指定 Session。 */
    protected Agent resumeAgent(HermesConfig config, String sessionId) {
        return Agent.resume(config, sessionId);
    }

    /** 测试替换点：启动 Agent 的交互循环。 */
    protected void runAgent(Agent agent) {
        agent.run();
    }

}
