package com.skcto.hermes.compress;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.bean.ContextCheckpoint;
import com.skcto.hermes.bean.ModelMessage;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <h2>Checkpoint 关键字面量提取器</h2>
 *
 * <p>从旧 checkpoint、新消息正文和工具调用参数中确定性提取路径、URL、版本号等必须
 * 原样保留的内容。这些值不交给 LLM 自由改写，而是写入
 * {@link ContextCheckpoint#getCriticalArtifacts()}，随后由
 * {@link CheckpointQualityValidator} 检查覆盖完整性。</p>
 *
 * <p>提取顺序使用 {@link LinkedHashSet} 保持稳定并去重，最多保留 40 项，防止异常输入
 * 让 checkpoint 无限膨胀。</p>
 */
final class CriticalArtifactExtractor {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_ARTIFACTS = 40;
    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("https?://[^\\s\\\"'<>]+"),
            Pattern.compile("(?:[A-Za-z]:\\\\|\\\\\\\\)[^\\s\\\"'<>]+"),
            Pattern.compile("(?<![\\p{L}\\p{N}_/])/(?:[\\p{L}\\p{N}_.-]+/)+[\\p{L}\\p{N}_.-]+"),
            Pattern.compile("(?<![\\p{L}\\p{N}_])v?\\d+\\.\\d+(?:\\.\\d+)*(?:[-+][\\p{L}\\p{N}_.-]+)?")
    );

    /**
     * 合并旧 checkpoint 中的字面量，并从本轮新增消息提取新的关键值。
     *
     * @param previous 已提交的旧 checkpoint，可为 {@code null}
     * @param messages 新进入摘要覆盖范围的消息，可为 {@code null}
     * @return 按首次出现顺序排列、去重且限长的关键字面量
     */
    List<String> extract(ContextCheckpoint previous, List<ModelMessage> messages) {
        Set<String> artifacts = new LinkedHashSet<>();
        if (previous != null) artifacts.addAll(previous.getCriticalArtifacts());
        if (messages != null) {
            for (ModelMessage message : messages) {
                addMatches(artifacts, message.getContent());
                if (message.getToolCalls() != null) {
                    try {
                        addMatches(artifacts, MAPPER.writeValueAsString(message.getToolCalls()));
                    } catch (Exception ignored) {
                        // 工具调用的序列化错误由其他协议校验负责，此处不应中断上下文压缩。
                    }
                }
                if (artifacts.size() >= MAX_ARTIFACTS) break;
            }
        }
        return new ArrayList<>(artifacts).subList(0, Math.min(artifacts.size(), MAX_ARTIFACTS));
    }

    /** 对一段不可信文本逐个执行白名单正则，并把命中项加入有序集合。 */
    private void addMatches(Set<String> artifacts, String text) {
        if (text == null || text.isBlank()) return;
        for (Pattern pattern : PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find() && artifacts.size() < MAX_ARTIFACTS) {
                artifacts.add(trimPunctuation(matcher.group()));
            }
        }
    }

    /** 去掉自然语言句末标点，避免把标点误认为 URL、路径或版本号的一部分。 */
    private String trimPunctuation(String value) {
        return value.replaceFirst("[),.;:!?，。；：！？]+$", "");
    }
}
