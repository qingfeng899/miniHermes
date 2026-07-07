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
 * 轨迹收集器TrajectoryCollector
 * <p>用于从已完成的会话中学习。
 * 通过收集历史交互数据来持续改进Agent的能力。</p>
 */
public class TrajectoryCollector {
    private static final Logger logger = LoggerFactory.getLogger(TrajectoryCollector.class);
    private static final ObjectMapper mapper = new ObjectMapper()
            // 1. 关闭日期输出为时间戳
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            // 2. 注册Java8时间模块，支持LocalDateTime/LocalDate等序列化
            .registerModule(new JavaTimeModule())
            // 3. 序列化时，字段值为null则不输出该JSON键
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private final Path trajectoriesDir;

    private final Path completedFile;
    private final Path failedFile;

    private final Path compressedDir;

    // 队列
    private final BlockingQueue<TrajectoryEntry> pendingTrajectories = new LinkedBlockingQueue<>();

    // 线程运行状态
    private volatile boolean running = false;

    // 后台线程
    private Thread processingThread;

    /**
     * 会话跟踪
     */
    private final Map<String, TrajectorySession> activeSessions = new HashMap<>();

    public TrajectoryCollector() {
        this.trajectoriesDir = Constants.getHermesHome().resolve("trajectories");

        this.completedFile = trajectoriesDir.resolve("trajectory_samples.jsonl");
        this.failedFile = trajectoriesDir.resolve("failed_trajectories.jsonl");
        this.compressedDir = trajectoriesDir.resolve("compressed");

        //不存在就创建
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
     * 从队列中获取数据
     * <p>内部调用{@link #processTrajectory(TrajectoryEntry)}本地保存消息</p>
     */
    private void processLoop() {
        while (running) {
            //从队列中读取
            try {
                TrajectoryEntry entry = pendingTrajectories.take();

                //将数据存入硬盘中
                processTrajectory(entry);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();//中断
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * 数据
     * @param entry
     */
    private void processTrajectory(TrajectoryEntry entry) {
        //先存入硬盘
        saveTrajectory(entry);
    }

    /**
     * 保存轨迹数据到磁盘
     * @param entry
     */
    private void saveTrajectory(TrajectoryEntry entry) {
        Path targetFile = entry.isCompleted() ? completedFile : failedFile;

        try {
            String json = mapper.writeValueAsString(entry) + "\n";//一个json占一行

            Files.writeString(targetFile, json, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 轨迹会话开启
     * <p>封装：新建{@link TrajectorySession}，并保存到{@link #activeSessions}</p>
     * @param sessionId 会话ID
     * @param model 模型名称
     */
    public void startSession(String sessionId, String model) {

        TrajectorySession trajectorySession = new TrajectorySession(sessionId, model);

        activeSessions.put(sessionId, trajectorySession);
    }

    /**
     * 轨迹会话：添加消息 到 特定会话
     *
     * @param sessionId 用于指定会话
     * @param modelMessage 要添加到会话中的消息
     */
    public void addMessage(String sessionId, ModelMessage modelMessage) {
        TrajectorySession session = activeSessions.get(sessionId);
        if (session != null) {
            session.addMessage(modelMessage);
        }
    }

    /**
     * 轨迹会话：结束特定会话
     * <p>移除内存中的session，将其添加到轨迹的消息队列中</p>
     * @param sessionId
     * @param completed
     */
    public void endSession(String sessionId ,boolean completed) {
        TrajectorySession trajectorySession = activeSessions.remove(sessionId);
        if (trajectorySession != null) {
            TrajectoryEntry entry = trajectorySession.toEntry(completed);
            pendingTrajectories.offer(entry);
        }
    }


    /**
     * 关闭轨迹收集器
     */
    public void shutdown() {
        running = false;
        if (processingThread != null) {
            processingThread.interrupt();
        }
        //保存队列中未处理完成的数据
        TrajectoryEntry trajectoryEntry;
        while ((trajectoryEntry = pendingTrajectories.poll()) != null) {
            saveTrajectory(trajectoryEntry);
        }
    }
}
