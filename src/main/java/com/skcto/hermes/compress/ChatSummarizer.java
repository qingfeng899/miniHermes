package com.skcto.hermes.compress;

import com.skcto.hermes.bean.ModelMessage;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 聊天记录压缩与关键信息提取工具
 */
public class ChatSummarizer {

    // 行动项触发词
    private static final List<String> ACTION_TRIGGERS = Arrays.asList(
            "需要", "必须", "要做", "去做", "负责", "安排", "跟进", "处理",
            "完成", "提交", "发送", "通知", "确认", "检查", "更新", "准备"
    );

    // 决定/结论触发词
    private static final List<String> DECISION_TRIGGERS = Arrays.asList(
            "决定", "确定", "同意", "批准", "通过", "采用", "选择", "敲定",
            "最终", "结论", "定了", "就这样", "没问题", "ok", "好的"
    );


    // 低信息量词（过滤用）
    private static final List<String> LOW_INFO_PATTERNS = Arrays.asList(
            "^(嗯|哦|哈|啊|好|ok|okay|yes|no|嗯嗯|哦哦|好的|收到|明白|了解|知道了|好的好的)$"
    );

    // 话题关键词（中文）
    private static final List<String> TOPIC_KEYWORDS_CN = Arrays.asList(
            "项目", "需求", "设计", "开发", "测试", "上线", "发布", "版本",
            "预算", "时间", "计划", "方案", "问题", "风险", "会议", "文档",
            "接口", "数据", "用户", "功能", "优化", "修复", "部署", "代码"
    );


    /**
     * 压缩消息
     * @param messages
     * @return
     */
    public String summarize(List<ModelMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return "无历史对话";
        }

        //过滤低信息量消息
        List<ModelMessage> filtered = filterLowInfo(messages);

//        // 合并连续同人消息
//        List<ModelMessage> merged = mergeContinuous(filtered);

        // 生成压缩摘要行（保留重要+去重相似）
        List<String> compressedLines = buildCompressedLines(filtered);

        // 构建摘要字符串
        return compressedLines.toString();
    }



    /**
     * 过滤低信息量消息
     * @param messages
     * @return
     */
    private List<ModelMessage> filterLowInfo(List<ModelMessage> messages) {
        Pattern lowInfoPattern = Pattern.compile(
                String.join("|", LOW_INFO_PATTERNS),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

        return messages.stream()
                .filter(m -> {
                    String content = m.getContent() != null ? m.getContent() : "";
                    String trimmed = content.trim();
                    // 过滤空消息
                    if (trimmed.isEmpty()) return false;
                    // 过滤极短低信息消息（<= 2 个有效字符）
                    if (trimmed.length() <= 2) return false;
                    // 过滤纯符号
                    if (trimmed.matches("[\\p{Punct}\\s]+")) return false;
                    // 过滤低信息关键词
                    return !lowInfoPattern.matcher(trimmed).matches();
                })
                .collect(Collectors.toList());
    }


    /**
     * 生成对话消息的压缩摘要行列表
     * <p>通过信息量打分、相似度去重筛选高价值消息，最终按原始对话顺序输出格式化的摘要内容，
     * 用于在有限上下文空间内保留核心对话信息。</p>
     *
     * <p>核心处理流程：
     * <ol>
     * <li>信息量打分：基于关键词命中度与内容长度综合评分，内容长度处于20-100字区间得分更高</li>
     * <li>分值过滤：按分数降序排列，跳过得分低于0.1的低价值消息</li>
     * <li>相似度去重：基于字符级 Jaccard 系数判定内容重复度，相似度超过0.5的内容仅保留分数最高的一条</li>
     * <li>格式处理：超过80字符的内容自动截断并追加省略号，统一输出为「[角色标识] 内容」的格式</li>
     * <li>顺序还原：将筛选后的摘要按原始消息列表的对话先后顺序重新排列</li>
     * <li>数量控制：{@code [5,原消息/3]} 最终返回的摘要条数不低于5条，且不超过原始消息总数的 1/3</li>
     * </ol>
     * </p>
     *
     * <p><b>注意：</b>该方法会修改入参列表中每个 {@code ModelMessage} 对象的 {@code role} 属性，
     * 为其拼接对应原始序号作为前缀，属于对入参对象的副作用修改。</p>
     *
     * @param messages 待处理的原始对话消息列表
     * @return 格式化后的压缩摘要行集合，按原始对话先后顺序排列
     */
    private List<String> buildCompressedLines(List<ModelMessage> messages) {
        // 1. 用HashMap存储每条消息的分数（替代原有的Map.Entry写法）
        Map<ModelMessage, Double> scoreMap = new HashMap<>();
        for (int i = 0; i < messages.size(); i++) {
            ModelMessage msg = messages.get(i);
            String roleNum = i + msg.getRole();
            msg.setRole(roleNum);
            scoreMap.put(msg, scoreMessage(msg));
        }

        // 2. 复制消息列表，按分数降序排序
        List<ModelMessage> sortedMessages = new ArrayList<>(messages);
        sortedMessages.sort((a, b) -> Double.compare(scoreMap.get(b), scoreMap.get(a)));

        List<String> result = new ArrayList<>();
        List<String> selected = new ArrayList<>();
        int maxCount = Math.max(5, messages.size() / 3);

        // 3. 按分数从高到低遍历，做相似度去重
        for (ModelMessage msg : sortedMessages) {
            double score = scoreMap.get(msg);
            if (score < 0.1) {
                continue; // 分数过低直接跳过
            }

            String content = msg.getContent() != null ? msg.getContent() : "";
            //先判断是否在结果集中相似，
            // 不是则后面加入结果集
            boolean tooSimilar = selected.stream()
                    .anyMatch(prev -> jaccardSimilarity(prev, content) > 0.5);

            if (!tooSimilar) {
                //不相似，加入结果集
                selected.add(content);

                String display = content.length() > 80  // 截断超长内容
                        ? content.substring(0, 80) + "…"
                        : content;
                String sender = msg.getRole() != null ? msg.getRole() : "unknown";
                result.add("[" + sender + "] " + display);
            }

            if (result.size() >= maxCount) {
                break;
            }
        }

        // 4. 按原始消息顺序重排（逻辑完全保留原实现）
        result.sort(Comparator.comparingInt(line -> {
            for (int i = 0; i < messages.size(); i++) {
                String sender = messages.get(i).getRole() != null ? messages.get(i).getRole() : "unknown";
                if (line.contains(sender)) {
                    return i;
                }
            }
            return Integer.MAX_VALUE;
        }));

        return result;
    }

    /**
     * 为 单条 消息打分
     * <p>上游{@link #buildCompressedLines(List)}调用此方法，为消息打分</p>
     * @param msg
     * @return
     */
    private double scoreMessage(ModelMessage msg) {
        String text = msg.getContent() != null ? msg.getContent() : "";
        int len = text.length();
        if (len < 4) return 0.0;

        double score = 0.0;

        // 长度分：20-100 字最佳
        if (len >= 20 && len <= 100) score += 0.3;
        else if (len > 100) score += 0.2;
        else score += 0.1;

        // 关键词命中分
        List<String> allTriggers = new ArrayList<>();
        allTriggers.addAll(ACTION_TRIGGERS);
        allTriggers.addAll(DECISION_TRIGGERS);
        allTriggers.addAll(TOPIC_KEYWORDS_CN);
        long hits = allTriggers.stream()
                .filter(t -> text.toLowerCase().contains(t.toLowerCase()))
                .count();
        score += Math.min(hits * 0.1, 0.5);

        // 包含数字（时间、数量、版本号）加分
        if (text.matches(".*\\d+.*")) score += 0.1;

        // 包含 URL 加分
        if (text.contains("http") || text.contains("www.")) score += 0.1;

        // 问题句降权（已单独提取）
        if (text.endsWith("?") || text.endsWith("？")) score -= 0.1;

        return score;
    }

    /**
     * 杰卡德相似度（Jaccard Similarity）用于比较有限样本集之间的相似性和多样性。
     * <p>{@link #buildCompressedLines(List)}调用此方法为打分后的message去重</p>
     * @param a
     * @param b
     * @return
     */
    private double jaccardSimilarity(String a, String b) {
        Set<Character> setA = new HashSet<>();
        for (char c : a.toCharArray()) setA.add(c);
        Set<Character> setB = new HashSet<>();
        for (char c : b.toCharArray()) setB.add(c);
        Set<Character> inter = new HashSet<>(setA);
        inter.retainAll(setB);
        Set<Character> union = new HashSet<>(setA);
        union.addAll(setB);
        return union.isEmpty() ? 0.0 : (double) inter.size() / union.size();
    }
}