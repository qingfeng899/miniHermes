package com.skcto.hermes.manager;

/**
 * 打开 Session 时使用的显式生命周期模式。
 *
 * <p>使用枚举而不是布尔参数，是为了让调用点直接表达“新建”还是“恢复”，并防止
 * 恢复失败后意外创建空会话。</p>
 */
public enum SessionOpenMode {
    /** 新建会话；同 ID 已存在时失败，绝不覆盖历史数据。 */
    NEW,
    /** 恢复会话；目标不存在或不可读取时失败，绝不静默新建。 */
    RESUME
}
