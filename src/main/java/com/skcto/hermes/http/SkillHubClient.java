package com.skcto.hermes.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.skcto.hermes.utils.ZipUtils;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public class SkillHubClient {
    private static final Logger logger = LoggerFactory.getLogger(SkillHubClient.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    // Registry endpoints
    private static final String CLAWHUB_API = "https://clawhub.ai/api/v1";

    private final OkHttpClient httpClient;
    /** {@code ~/.skhermes/skills/}*/
    private final Path skillsDir;
    private String registryUrl;
    private String apiToken;

    public SkillHubClient(Path skillsDir) {
        if (!Files.exists(skillsDir)) {
            try {
                Files.createDirectories(skillsDir);
                logger.info("创建skills目录: {}", skillsDir);
            } catch (Exception e) {
                logger.error("创建skills目录失败: {}", skillsDir, e);
            }
        }
        this.skillsDir = skillsDir;
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build();

        this.registryUrl = System.getenv("SKILL_REGISTRY_URL");
        if (registryUrl == null) {
            this.registryUrl = CLAWHUB_API;
        }

        this.apiToken = System.getenv("SKILL_API_TOKEN");
        if (apiToken == null) {
            logger.warn("请配置SKILL_API_TOKEN");
        }
    }

    /**
     * 根据名称，在skillHub上搜索skill
     * @param query skill名称
     * @param limit 查询几条
     * @return
     */
    public List<SkillInfo> search(String query, int limit) {
        //url = registryUrl + "/search?q=" + query + "&limit=" + limit;
        HttpUrl httpUrl = HttpUrl.parse(registryUrl);
        if (httpUrl == null) {
            throw new IllegalArgumentException("registryUrl 格式非法: " + registryUrl);
        }
        HttpUrl url = httpUrl.newBuilder()
                .addPathSegment("search")          // 拼接 /search 路径，自动处理前后斜杠
                .addQueryParameter("q", query)     // 添加查询参数 q，自动做URL编码
                .addQueryParameter("limit", String.valueOf(limit)) // 添加查询参数 limit，数字转字符串
                .build();

        //创建请求
        Request.Builder requestBuilder = new Request.Builder().url(url);
        if (apiToken != null) {
            requestBuilder.header("Authorization", "Bearer " + apiToken);
        }

        List<SkillInfo> results = new ArrayList<>();
        try(Response response = httpClient.newCall(requestBuilder.build()).execute()) {
            if (!response.isSuccessful()){
                throw  new IOException("搜索失败: " + response.code());
            }

            JsonNode root = mapper.readTree(response.body().string());

            //从root里封装结果
            JsonNode skills = root.path("results");
            if (skills.isArray()) {
                for (JsonNode skill : skills) {
                    results.add(new SkillInfo(
                            skill.path("slug").asText(),
                            skill.path("displayName").asText(),
                            skill.path("summary").asText(),
                            skill.path("version").asText(),
                            skill.path("ownerHandle").asText(),
                            skill.path("score").asDouble(0.0)
                    ));
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        return results;

    }

    /**
     * 安装skill
     * <p>若本地已有，则删除，此方法也被用于更新，见{@link #update(String)},{@link #syncAll()}</p>
     * <p></p>
     * @param skillId
     * @param version 若为{@code null}，则安装最新版本
     * @return
     */
    public boolean install(String skillId, String version){
        logger.info("下载skill中: {} (版本: {})", skillId, version != null ? version : "latest");
        Path skillPath = skillsDir.resolve(skillId );
        if (Files.exists(skillPath)) {
            logger.info("skill本地已存在，卸载已有的: {}", skillId);
            uninstall(skillId);
        }

        // Get skill metadata
        // https://registry.example.com/packages/file-tool/download?version=1.0.0
        HttpUrl baseHttpUrl = HttpUrl.parse(registryUrl);
        if (baseHttpUrl == null) {
            throw new IllegalArgumentException("registryUrl 格式非法: " + registryUrl);
        }
        HttpUrl.Builder urlBuilder = baseHttpUrl.newBuilder()
                .addPathSegment("packages")
                .addPathSegment(skillId)
                .addPathSegment("download");
        if (version != null) {
            urlBuilder.addQueryParameter("version", version);
        }
        HttpUrl url = urlBuilder.build();

        Request.Builder requestBuilder = new Request.Builder().url(url);
        if (apiToken != null) {
            requestBuilder.header("Authorization", "Bearer " + apiToken);
        }
        try(Response response = httpClient.newCall(requestBuilder.build()).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("未找到skill: " + skillId);
            }
            Path skillZip = skillsDir.resolve(skillId + ".zip");
            //创建并写入临时zip文件
            try (FileChannel channel = FileChannel.open(
                    skillZip,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING // 建议加上：文件已存在则清空重写
            )){

                ByteBuffer buffer = ByteBuffer.wrap(response.body().bytes());
                channel.write(buffer);

            }
            ZipUtils.unzip(skillZip.toString(), skillsDir + "/" + skillId);

            //删除skillZip
            Files.delete(skillZip);

        } catch (IOException e) {
            throw new RuntimeException(e);
        }


        return true;

    }


    /**
     * 同步所有已安装的技能到最新版本.
     */
    public Map<String, Boolean> syncAll() throws IOException {
        Map<String, Boolean> results = new HashMap<>();
        List<String> installed = listInstalled();

        for (String skillId : installed) {
            try {
                boolean updated = update(skillId);
                results.put(skillId, updated);
            } catch (Exception e) {
                logger.error("Failed to update {}: {}", skillId, e.getMessage());
                results.put(skillId, false);
            }
        }

        return results;
    }

    /**
     * 简单的更新skill版本
     */
    public boolean update(String skillId) throws IOException {
        logger.info("Updating skill: {}", skillId);
        return install(skillId, null);
    }


    /**
     * 卸载skill
     * @param skillId
     */
    public boolean uninstall(String skillId) {
        //1. 路径拼接 + 规范化 + 目录穿越校验
        Path targetDir = skillsDir.resolve(skillId).normalize();

        if (!targetDir.startsWith(skillsDir.normalize())) {
            throw new IllegalArgumentException("非法的技能ID，存在路径穿越风险: " + skillId);
        }

        // 2. 目录不存在直接返回false，未执行删除操作
        if (!Files.exists(targetDir)) {
            return false;
        }

        // 3. try-with-resources 自动关闭流，避免文件句柄泄漏
        try (var pathStream = Files.walk(targetDir)) {
            pathStream.sorted(Comparator.reverseOrder())
                    .forEach(path -> {
                        try {
                            Files.delete(path);
                        } catch (IOException e) {
                            // 包装为标准的未检查IO异常
                            throw new UncheckedIOException("删除文件失败: " + path, e);
                        }
                    });
        } catch ( IOException e) {
            throw  new RuntimeException(e);
        }

        return true;

    }

    /**
     * 查询已安装的技能
     */
    public List<String> listInstalled() throws IOException {
        if (Files.exists(skillsDir)) {
            //获取skillsDir下所有的文件夹名字
            return Files.list(skillsDir)
                    .filter(Files::isDirectory)    // 只保留文件夹
                    .map(Path::getFileName)        // 获取文件夹名称（Path对象）
                    .map(Path::toString)           // 转成字符串
                    .collect(Collectors.toList()); // 收集成List
        }
        return null;
    }




    // ==================== Skill Info Record ====================

    public record SkillInfo(
            String id,
            String name,
            String description,
            String version,
            String author,
            double rating
    ) {
        @Override
        public String toString() {
            return String.format("%s@%s - %s (⭐ %.1f)",
                    id, version, description, rating);
        }
    }
}
