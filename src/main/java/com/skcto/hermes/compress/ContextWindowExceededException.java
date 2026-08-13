package com.skcto.hermes.compress;

/**
 * 模型输入上下文无法在不破坏活动 turn 的前提下装入预算时抛出。
 *
 * <p>该异常由 {@link ContextManager#assemble(java.util.List, String, java.util.List)} 抛出，
 * 上层 {@link com.skcto.hermes.agent.Agent} 会将其转换为可理解的受控错误，而不是删除历史消息。</p>
 */
public class ContextWindowExceededException extends Exception {

    /**
     * @param message 面向日志或用户的预算超限说明
     */
    public ContextWindowExceededException(String message) {
        super(message);
    }
}
