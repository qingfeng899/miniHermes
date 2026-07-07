package com.skcto.hermes.bean;

import java.util.ArrayList;
import java.util.List;

/**
 * <h3>知识提取结果模型</h3>
 * <p>封装会话结束后 {@link com.skcto.hermes.extract.KnowledgeExtractor} 从对话中提取的结构化知识，
 * 包含洞察、已保存的记忆条目以及可选的技能候选。</p>
 *
 * <h3>字段说明</h3>
 * <table>
 *   <thead><tr><th>字段</th><th>来源</th><th>含义</th></tr></thead>
 *   <tbody>
 *     <tr><td>{@code insights}</td><td>LLM 从对话中归纳</td><td>本次会话中提取的关键事实/偏好/决策列表</td></tr>
 *     <tr><td>{@code memoriesSaved}</td><td>经 {@code shouldSaveToMemory} 过滤后</td><td>已成功写入 {@link com.skcto.hermes.manager.MemoryManager} 的条目</td></tr>
 *     <tr><td>{@code skillCandidate}</td><td>LLM 从可复用工作流中总结</td><td>技能文档候选内容，对话满足工具调用次数等阈值时才不为 {@code null}</td></tr>
 *   </tbody>
 * </table>
 *
 * <h3>数据流</h3>
 * <pre>{@code
 * KnowledgeExtractor.onSessionEnd(sessionId, messages)
 *   → ExtractionResult result = new ExtractionResult();
 *   → result.setInsights(extractInsights(messages))       // 1. LLM 提取洞察
 *   → result.addMemorySaved(insight)                      // 2. 逐条过滤 + 持久化
 *   → result.setSkillCandidate(skillContent)              // 3. 可选技能提取
 *   → return result;
 * }</pre>
 *
 * <h3>使用示例</h3>
 * <pre>{@code
 * ExtractionResult result = extractor.onSessionEnd(sessionId, messages);
 *
 * System.out.println("提取洞察: " + result.getInsights().size() + " 条");
 * System.out.println("已保存记忆: " + result.getMemoriesSaved().size() + " 条");
 *
 * if (result.hasSkillCandidate()) {
 *     // 技能内容的长度 > 100 才被视为有效候选
 *     String skillDoc = result.getSkillCandidate();
 *     skillManager.registerSkill(skillDoc);
 * }
 * }</pre>
 *
 * @see com.skcto.hermes.extract.KnowledgeExtractor
 * @see com.skcto.hermes.manager.MemoryManager
 */
public class ExtractionResult {

    /** 从对话中提取的关键洞察列表（用户偏好、重要决策、配置信息等） */
    private List<String> insights = new ArrayList<>();

    /**
     * 已成功持久化到记忆文件的条目列表。
     *
     * <p>并非所有 {@code insights} 都会保存到此列表——
     * 只有通过 {@code shouldSaveToMemory} 过滤（长度 ≥ 30 字符且包含特定关键词）
     * 的洞察才会被添加到这里。
     */
    private List<String> memoriesSaved = new ArrayList<>();

    /**
     * 技能文档候选内容。
     * <p>仅当对话满足可复用工作流条件（工具调用 ≥ 3 次、用户消息 ≥ 2 条、
     * 总消息 ≥ 6 条）且 LLM 生成的内容长度 > 100 字符时，才赋值为非 {@code null}。
     */
    private String skillCandidate;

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
     * 获取已保存到记忆文件的条目列表。
     *
     * @return 成功持久化的记忆条目列表，可能为空
     */
    public List<String> getMemoriesSaved() { return memoriesSaved; }

    /**
     * 将一条洞察添加到已保存列表。
     *
     * <p>由 {@code KnowledgeExtractor.onSessionEnd} 在成功写入
     * {@link com.skcto.hermes.manager.MemoryManager} 后调用。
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
     * 判断本次会话是否提取到了有效的技能候选。
     *
     * <p>仅当 {@code skillCandidate} 非 {@code null} 且非空字符串时返回 {@code true}，
     * 此时可将此技能注册到技能管理器中。
     *
     * @return {@code true} 表示存在可注册的技能文档
     */
    public boolean hasSkillCandidate() {
        return skillCandidate != null && !skillCandidate.isEmpty();
    }
}