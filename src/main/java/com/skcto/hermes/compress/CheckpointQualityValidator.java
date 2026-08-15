package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.ModelMessage;

import java.util.HashSet;
import java.util.List;

/**
 * <h2>Checkpoint 确定性质量门禁</h2>
 *
 * <p>LLM 负责生成语义摘要，本类负责执行不依赖模型判断的硬约束：字段数量、单项长度、
 * 空值、重复项以及关键字面量覆盖。只有通过门禁的候选才允许由 {@link ContextManager}
 * 替换当前 checkpoint。</p>
 *
 * <p>这里不评价摘要是否“写得好”，只拒绝能够被程序明确判定为不完整或异常膨胀的结果。</p>
 */
final class CheckpointQualityValidator {
    private static final int MAX_ITEMS_PER_SECTION = 40;
    private static final int MAX_ITEM_LENGTH = 1000;
    private static final int MAX_GOAL_LENGTH = 2000;

    private final CriticalArtifactExtractor artifactExtractor = new CriticalArtifactExtractor();

    /**
     * 判断候选是否满足结构上限，并完整保留预期关键字面量。
     *
     * @param candidate LLM 生成并由摘要服务补全元数据的候选
     * @param previous 已提交的旧 checkpoint，首次压缩时可为 {@code null}
     * @param newlyCoveredMessages 本轮新纳入摘要范围的权威消息副本
     * @return 所有确定性质量约束均满足时返回 {@code true}
     */
    boolean isAcceptable(
            ContextCheckpoint candidate,
            ContextCheckpoint previous,
            List<ModelMessage> newlyCoveredMessages) {
        if (candidate == null || candidate.getGoal().length() > MAX_GOAL_LENGTH) return false;
        if (!validList(candidate.getFacts())
                || !validList(candidate.getDecisions())
                || !validList(candidate.getConstraints())
                || !validList(candidate.getCompletedActions())
                || !validList(candidate.getOpenQuestions())
                || !validList(candidate.getUserPreferences())
                || !validList(candidate.getImportantToolResults())
                || !validList(candidate.getCriticalArtifacts())) {
            return false;
        }
        List<String> expectedArtifacts = artifactExtractor.extract(previous, newlyCoveredMessages);
        return candidate.getCriticalArtifacts().containsAll(expectedArtifacts);
    }

    /** 校验单个结构化列表的数量、空值、长度和完全重复项。 */
    private boolean validList(List<String> values) {
        if (values == null || values.size() > MAX_ITEMS_PER_SECTION) return false;
        HashSet<String> unique = new HashSet<>();
        for (String value : values) {
            if (value == null || value.isBlank() || value.length() > MAX_ITEM_LENGTH || !unique.add(value)) {
                return false;
            }
        }
        return true;
    }
}
