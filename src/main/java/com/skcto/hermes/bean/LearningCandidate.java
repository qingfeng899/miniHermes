package com.skcto.hermes.bean;

import java.util.List;

/**
 * 学习提取产生的可审计候选。
 *
 * <p>该对象只描述审核队列中的提案；即使 {@code kind} 为 {@code MEMORY} 或
 * {@code SKILL}，处于候选状态时也不会进入 system prompt、写入正式记忆或安装技能。</p>
 *
 * @param id 候选唯一标识
 * @param kind 候选类型：{@code MEMORY} 或 {@code SKILL}
 * @param content 待审核的候选正文
 * @param sourceSessionId 首次产生候选的 Session ID
 * @param evidenceMessageIds 可回查的原始消息 ID
 * @param status 审核状态，当前自动链路只写入 {@code PENDING}
 * @param occurrenceCount 相同指纹候选累计出现次数
 * @param createdAt 首次登记时间戳（毫秒）
 * @param lastSeenAt 最近一次重复出现时间戳（毫秒）
 */
public record LearningCandidate(
        String id,
        String kind,
        String content,
        String sourceSessionId,
        List<String> evidenceMessageIds,
        String status,
        int occurrenceCount,
        long createdAt,
        long lastSeenAt) {
}
