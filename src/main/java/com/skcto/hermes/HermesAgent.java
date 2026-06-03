package com.skcto.hermes;

import com.skcto.hermes.config.HermesConfig;
import picocli.CommandLine;

import java.io.IOException;
import java.util.concurrent.Callable;


@CommandLine.Command(name = "hermes-agent",
        mixinStandardHelpOptions = true, version = "0.1.0",
        description = "Hermes Agent - A versatile AI agent framework in Java.",
        subcommands = {
            ChatCommend.class
        }
)
public class HermesAgent implements Callable<Integer> {

    static void main(String[] args) {
        int exitCode = new CommandLine(new HermesAgent())
                .setExecutionExceptionHandler(
                        (ex, cmd, parseResult) -> {
                            System.err.println(ex.getMessage());
                            return 1;
                        })
                .execute(args);
        System.exit(exitCode);
    }

    @Override
    public Integer call() throws Exception {
        return new ChatCommend().call();
    }

}
