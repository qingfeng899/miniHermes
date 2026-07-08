package com.skcto.hermes.collector;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.skcto.hermes.bean.ModelMessage;
import com.skcto.hermes.bean.TrajectoryEntry;
import com.skcto.hermes.bean.TrajectorySession;
import com.skcto.hermes.constant.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * <h3>轨迹收集器</h3>
 *
 * <p>负责收集、持久化和管理 Agent 的对话轨迹数据，是自进化系统的数据来源。</p>
 *
 * <h3>核心设计</h3>
 * <ul>
 *   <li><b>异步写入</b> — 后台守护线程从 {@link #pendingTrajectories} 阻塞队列中取数据，
 *       避免阻塞 Agent 主流程</li>
 *   <li><b>双文件分流</b> — 根据 {@code completed} 标志分别写入
 *       {@code trajectory_samples.jsonl}（正常样本）或
 *       {@code failed_trajectories.jsonl}（失败样本）</li>
 *   <li><b>会话跟踪</b> — 通过 {@link #activeSessions} 维护运行中的会话，
 *       结束时转为 {@link TrajectoryEntry} 投入队列</li>
 * </ul>
 *
 * <h3>文件结构</h3>
 * <pre>
 * ~/.skhermes/trajectories/
 * ├── trajectory_samples.jsonl   ← completed=true 的轨迹
 * ├── failed_trajectories.jsonl  ← completed=false 的轨迹
 * └── compressed/                ← 预留：压缩归档目录
 * </pre>
 *
 * @see TrajectorySession
 * @see TrajectoryEntry
 */
public class TrajectoryCollector {
    private static final Logger logger = LoggerFactory.getLogger(TrajectoryCollector.class);

    private static final ObjectMapper mapper = new ObjectMapper()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .registerModule(new JavaTimeModule())
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    /** 轨迹数据根目录：{@code ~/.skhermes/trajectories/} */
    private final Path trajectoriesDir;
    /** 正常完成的轨迹文件：{@code trajectory_samples.jsonl} */
    private final Path completedFile;
    /** 异常终止的轨迹文件：{@code failed_trajectories.jsonl} */
    private final Path failedFile;
    /** 预留：压缩归档目录 */
    private final Path compressedDir;

    /** 轨迹写入队列，后台线程异步消费 */
    private final BlockingQueue<TrajectoryEntry> pendingTrajectories = new LinkedBlockingQueue<>();
    /** 后台线程运行标志，{@code false} 时线程退出 */
    private volatile boolean running = false;
    /** 后台处理线程（守护线程） */
    private Thread processingThread;
    /** 运行中的会话映射，key 为 sessionId */
    private final Map<String, TrajectorySession> activeSessions = new HashMap<>();

    /**
     * 创建轨迹收集器，初始化目录结构并启动后台处理线程。
     */
    public TrajectoryCollector() {
        this.trajectoriesDir = Constants.getHermesHome().resolve("trajectories");
        this.completedFile = trajectoriesDir.resolve("trajectory_samples.jsonl");
        this.failedFile = trajectoriesDir.resolve("failed_trajectories.jsonl");
        this.compressedDir = trajectoriesDir.resolve("compressed");

        try {
            Files.createDirectories(trajectoriesDir);
            Files.createDirectories(compressedDir);
        } catch (IOException e) {
            logger.error("Failed to create trajectories directory: {}", e.getMessage());
        }

        startBackgroundProcessing();
    }

    /**
     * 启动守护线程
     * <p>调用{@link #processLoop()}写入 trajectory_samples.jsonl</p>
     */
    private void startBackgroundProcessing() {
        running = true;
        processingThread = new Thread(this::processLoop);
        processingThread.setDaemon(true);
        processingThread.setName("trajectory-processor");
        processingThread.start();
    }

    /**
     * 后台处理循环，持续从阻塞队列中取出轨迹条目写入磁盘。
     *
     * <p>正常运行时通过 {@link java.util.concurrent.LinkedBlockingQueue#take()} 阻塞等待。
     * 当 {@link #shutdown()} 调用 {@link Thread#interrupt()} 时，
     * {@code take()} 抛出 {@link InterruptedException}，此时直接退出循环。
     * 队列中剩余的未处理条目由 {@link #shutdown()} 自行排空。</p>
     */
    private void processLoop() {
        while (running) {
            try {
                TrajectoryEntry entry = pendingTrajectories.take();
                processTrajectory(entry);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    /**
     * 轨迹条目处理入口，当前直接写入磁盘，预留后续扩展（压缩、分析等）。
     *
     * @param entry 待处理的轨迹条目
     */
    private void processTrajectory(TrajectoryEntry entry) {
        saveTrajectory(entry);
    }

    /**
     * 将轨迹条目序列化为 JSON 并追加写入对应文件。
     *
     * <p>根据 {@link TrajectoryEntry#isCompleted()} 分流：
     * <ul>
     *   <li>{@code true} → {@code trajectory_samples.jsonl}（可用于后续学习）</li>
     *   <li>{@code false} → {@code failed_trajectories.jsonl}（用于问题排查）</li>
     * </ul>
     *
     * @param entry 待持久化的轨迹条目
     */
    private void saveTrajectory(TrajectoryEntry entry) {
        Path targetFile = entry.isCompleted() ? completedFile : failedFile;
        try {
            String json = mapper.writeValueAsString(entry) + "\n";
            Files.writeString(targetFile, json, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 开启一个新的轨迹会话。
     *
     * <p>Agent 会话开始时调用，创建 {@link TrajectorySession} 并存入 {@link #activeSessions}。</p>
     *
     * @param sessionId 会话唯一标识
     * @param model     当前使用的模型名称
     */
    public void startSession(String sessionId, String model) {
        TrajectorySession trajectorySession = new TrajectorySession(sessionId, model);
        activeSessions.put(sessionId, trajectorySession);
    }

    /**
     * 向指定会话追加一条消息。
     *
     * <p>Agent 每收到一条模型消息或工具结果时调用。</p>
     *
     * @param sessionId    目标会话 ID
     * @param modelMessage 要追加的消息（含 role、content、toolCalls 等）
     */
    public void addMessage(String sessionId, ModelMessage modelMessage) {
        TrajectorySession session = activeSessions.get(sessionId);
        if (session != null) {
            session.addMessage(modelMessage);
        }
    }

    /**
     * 结束指定轨迹会话。
     *
     * <p>从 {@link #activeSessions} 移除，转为 {@link TrajectoryEntry} 投入写入队列。</p>
     *
     * @param sessionId 要结束的会话 ID
     * @param completed {@code true} 正常结束（存入 samples），{@code false} 异常终止（存入 failed）
     */
    public void endSession(String sessionId, boolean completed) {
        TrajectorySession trajectorySession = activeSessions.remove(sessionId);
        if (trajectorySession != null) {
            TrajectoryEntry entry = trajectorySession.toEntry(completed);
            pendingTrajectories.offer(entry);
        }
    }

    /**
     * 关闭轨迹收集器。
     *
     * <p>停止后台线程 → 发送中断信号 → 排空队列中剩余条目 → 写入磁盘。
     * 确保进程退出前所有轨迹数据都已持久化。</p>
     */
    public void shutdown() {
        running = false;
        if (processingThread != null) {
            processingThread.interrupt();
        }
        TrajectoryEntry trajectoryEntry;
        while ((trajectoryEntry = pendingTrajectories.poll()) != null) {
            saveTrajectory(trajectoryEntry);
        }
    }
}
