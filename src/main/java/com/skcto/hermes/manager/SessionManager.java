package com.skcto.hermes.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.skcto.hermes.bean.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class SessionManager {
    private static final Logger logger = LoggerFactory.getLogger(SessionManager.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private final Path sessionsDir;
    private final Map<String, Session> activeSessions;

    public SessionManager(Path dataDir) {
        this.sessionsDir = dataDir.resolve("memory").resolve("sessions");
        this.activeSessions = new ConcurrentHashMap<>();

        try {
            Files.createDirectories(sessionsDir);
        } catch (IOException e) {
            logger.error("Failed to create sessions directory: {}", e.getMessage());
        }
    }

    /**
     * 获取或创建会话。
     * <p>同时放入{@link #activeSessions}缓存中</p>
     *
     * <pre>
     * 请求会话 (getSession)
     *     ↓
     * 检查内存缓存 (activeSessions)
     *     ↓
     * 存在 → 直接返回
     *     ↓
     * 不存在 → 尝试从磁盘加载
     *     ↓
     * 文件存在 → 解析 JSON → 返回 Session
     *     ↓
     * 文件不存在 → 创建新 Session → 返回
     * </pre>
     *
     * @param sessionId 会话唯一标识
     */
    public  Session getSession(String sessionId) {
        return activeSessions.computeIfAbsent(sessionId,id ->{
            try {
                return loadSession(id);
            } catch (IOException e) {
                logger.warn("磁盘加载session失败 {}", e.getMessage());
                return new Session(id);
            }
        });
    }

    /**
     * 从磁盘中加载Session
     *
     * @param sessionId
     * @return
     * @throws IOException
     */
    private Session loadSession(String sessionId) throws IOException {
        Path sessionFile = sessionsDir.resolve(sessionId + ".json");
        if (Files.exists(sessionFile)) {

            // 本地文件读取json数据，然后掉用实体类里的自带的fromJson方法转成对象
            ObjectNode json = (ObjectNode)mapper.readTree(sessionFile.toFile());
            return Session.fromJson(sessionId, json);

            /**
             *  调用jackson提供的读取+自动反序列化方法
             *  但是不行，因为构造器要传入外部参数sessionId
             *  return mapper.readValue(sessionFile.toFile(), Session.class);
             *  注意：不要为了方便 Jackson 反序列化，就随便给业务类加一个无参构造器。
             *  如果业务上要求 id 必须在对象创建时指定，加无参构造会破坏类的封装性，可能产生非法对象，得不偿失。
             */

        }
        return new Session(sessionId);
    }

    /**
     * 保存session到磁盘
     * <p>以json格式<b>完全覆盖写入</b></p>
     * @param session
     */
    public void saveSession(Session session) {
        Path sessionFile = sessionsDir.resolve(session.id + ".json");
        try {
            mapper.writeValue(sessionFile.toFile(), session.toJson());
        } catch (IOException e) {
            logger.error("Failed to save session: {}", e.getMessage());
        }
    }

}
