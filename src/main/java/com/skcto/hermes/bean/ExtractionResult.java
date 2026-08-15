package com.skcto.hermes.bean;

import java.util.ArrayList;
import java.util.List;

/**
 * <h3>知识提取结果模型</h3>
 * <p>封装会话结束后 {@link com.skcto.hermes.extract.KnowledgeExtractor} 的提取结果，
 * 包含洞察、技能候选预览和已经写入审核队列的候选 ID。自动提取不会直接修改正式记忆或 Skill。</p>
 *
 * <h3>字段说明</h3>
 * <table>
 *   <thead><tr><th>字段</th><th>来源</th><th>含义</th></tr></thead>
 *   <tbody>
 *     <tr><td>{@code insights}</td><td>LLM 从对话中归纳</td><td>本次会话中提取的关键事实/偏好/决策列表</td></tr>
 *     <tr><td>{@code memoriesSaved}</td><td>旧版兼容字段</td><td>当前受控候选流程不会自动填充</td></tr>
 *     <tr><td>{@code skillCandidate}</td><td>LLM 从可复用工作流中总结</td><td>技能文档候选内容，对话满足工具调用次数等阈值时才不为 {@code null}</td></tr>
 *     <tr><td>{@code learningCandidateIds}</td><td>候选登记结果</td><td>已写入 SQLite PENDING 审核队列的候选 ID</td></tr>
 *   </tbody>
 * </table>
 *
 * <h3>数据流</h3>
 * <pre>{@code
 * KnowledgeExtractor.onSessionEnd(sessionId, messages)
 *   → ExtractionResult result = new ExtractionResult();
 *   → result.setInsights(extractInsights(messages))       // 1. LLM 提取洞察
 *   → candidateManager.stage("MEMORY", insight, ...)      // 2. 登记记忆候选
 *   → candidateManager.stage("SKILL", skillContent, ...) // 3. 登记技能候选
 *   → result.addLearningCandidateId(candidateId)
 *   → return result;
 * }</pre>
 *
 * <h3>使用示例</h3>
 * <pre>{@code
 * ExtractionResult result = extractor.onSessionEnd(sessionId, messages);
 *
 * System.out.println("提取洞察: " + result.getInsights().size() + " 条");
 * System.out.println("待审核候选: " + result.getLearningCandidateIds());
 * // skillCandidate 仅用于日志或审核预览，不能在这里自动安装。
 * }</pre>
 *
 * @see com.skcto.hermes.extract.KnowledgeExtractor
 * @see com.skcto.hermes.manager.LearningCandidateManager
 */
public class ExtractionResult {

    /** 从对话中提取的关键洞察列表（用户偏好、重要决策、配置信息等） */
    private List<String> insights = new ArrayList<>();

    /**
     * 旧版“自动保存记忆”结果列表。
     *
     * <p>为兼容已有调用暂时保留；当前受控学习链路只写入 PENDING 候选，
     * 因此正常情况下该列表为空。
     */
    private List<String> memoriesSaved = new ArrayList<>();

    /**
     * 技能文档候选内容。
     * <p>仅当对话满足可复用工作流条件（工具调用 ≥ 3 次、用户消息 ≥ 2 条、
     * 总消息 ≥ 6 条）且 LLM 生成的内容长度 > 100 字符时，才赋值为非 {@code null}。
     */
    private String skillCandidate;
    /** 已成功登记到 SQLite 审核队列的 PENDING 候选 ID。 */
    private List<String> learningCandidateIds = new ArrayList<>();

    /**
     * 创建一个空的提取结果（所有列表为空，技能候选为 {@code null}）。
     *
     * <p>用于以下场景：
     * <ul>
     *   <li>自动提取开关关闭时快速返回</li>
     *   <li>会话消息数不足时跳过提取</li>
     *   <li>作为无提取结果的占位返回值</li>
     * </ul>
     *
     * @return 所有字段均为默认值的空结果
     */
    public static ExtractionResult empty() {
        return new ExtractionResult();
    }

    /**
     * 获取提取到的洞察列表。
     *
     * @return 关键事实/偏好/决策的文本列表，可能为空
     */
    public List<String> getInsights() { return insights; }

    /**
     * 设置提取到的洞察列表。
     *
     * @param insights 洞察条目的字符串列表
     */
    public void setInsights(List<String> insights) { this.insights = insights; }

    /**
     * 获取旧版自动保存记忆的兼容结果列表。
     *
     * @return 当前受控候选流程下通常为空
     */
    public List<String> getMemoriesSaved() { return memoriesSaved; }

    /**
     * 将一条洞察添加到旧版已保存列表。
     *
     * <p>仅为兼容旧扩展保留；当前 {@code KnowledgeExtractor} 不调用此方法。</p>
     *
     * @param memory 已持久化的记忆条目内容
     */
    public void addMemorySaved(String memory) { this.memoriesSaved.add(memory); }

    /**
     * 获取技能文档候选内容。
     *
     * @return 技能文档的 Markdown 文本；若未提取到有效技能则返回 {@code null}
     */
    public String getSkillCandidate() { return skillCandidate; }

    /**
     * 设置技能文档候选内容。
     *
     * @param skillCandidate LLM 生成的技能文档，可为 {@code null}
     */
    public void setSkillCandidate(String skillCandidate) { this.skillCandidate = skillCandidate; }

    /**
     * 获取本轮成功登记的学习候选 ID。
     *
     * @return SQLite PENDING 审核队列中的候选 ID，可能为空
     */
    public List<String> getLearningCandidateIds() { return learningCandidateIds; }

    /**
     * 记录一条已经成功写入审核队列的候选 ID。
     *
     * @param candidateId 候选唯一标识
     */
    public void addLearningCandidateId(String candidateId) { this.learningCandidateIds.add(candidateId); }

    /**
     * 判断本次会话是否提取到了有效的技能候选。
     *
     * <p>仅当 {@code skillCandidate} 非 {@code null} 且非空字符串时返回 {@code true}，
     * 此时只表示存在可供审核的技能文本，不代表已经安装或允许自动注册。
     *
     * @return {@code true} 表示存在可审核的技能文档
     */
    public boolean hasSkillCandidate() {
        return skillCandidate != null && !skillCandidate.isEmpty();
    }
}
