package com.skcto.hermes.manager;

/**
 * 严格新建或恢复 Session 时产生的可分类失败。
 *
 * <p>调用方可以根据 {@link #getReason()} 区分“目标不存在”“同名冲突”和“存储损坏”，
 * 而不是解析异常文本。</p>
 */
public class SessionOpenException extends RuntimeException {
    /** 会话打开失败的稳定分类。 */
    public enum Reason {
        /** 严格恢复的目标不存在。 */
        NOT_FOUND,
        /** 新建时发现同 ID 会话已经存在。 */
        ALREADY_EXISTS,
        /** 会话存在，但数据库或旧 JSON 无法正确读取。 */
        LOAD_FAILED
    }

    private final Reason reason;
    private final String sessionId;

    /**
     * 创建不带底层原因的会话生命周期异常。
     *
     * @param reason 稳定失败分类
     * @param sessionId 相关 Session ID
     * @param message 面向日志或调用方的错误说明
     */
    public SessionOpenException(Reason reason, String sessionId, String message) {
        super(message);
        this.reason = reason;
        this.sessionId = sessionId;
    }

    /**
     * 创建由存储或反序列化异常引起的会话生命周期异常。
     *
     * @param reason 稳定失败分类
     * @param sessionId 相关 Session ID
     * @param message 面向日志或调用方的错误说明
     * @param cause 原始失败原因
     */
    public SessionOpenException(Reason reason, String sessionId, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
        this.sessionId = sessionId;
    }

    /** @return 稳定失败分类，供 CLI 或其他入口决定提示方式 */
    public Reason getReason() {
        return reason;
    }

    /** @return 触发异常的 Session ID */
    public String getSessionId() {
        return sessionId;
    }
}
