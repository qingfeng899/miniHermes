package com.skcto.hermes.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.skcto.hermes.constant.Constants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * YAML 配置文件管理类
 *
 * <h3>职责</h3>
 * <ul>
 *   <li><b>读取</b> — 从 ~/.skhermes/config.yaml 加载配置到内存 Map</li>
 *   <li><b>创建</b> — 首次运行时若文件不存在，自动生成默认配置并写入磁盘</li>
 *   <li><b>查询</b> — 提供 getApiKey()、getBaseUrl() 等便捷方法获取配置值</li>
 *   <li><b>保存</b> — 将修改后的配置数据序列化回 YAML 文件</li>
 * </ul>
 *
 * <h3>设计思路</h3>
 * <ul>
 *   <li>使用 Map&lt;String, Object&gt; 存储配置数据（而非 POJO 类），
 *       可灵活增删字段而不用同步改 Java 代码</li>
 *   <li>采用私有构造器 + 静态工厂方法 load()，
 *       确保外部创建实例时一定完成文件检查与初始化</li>
 *   <li>getFromYml() 支持点分隔路径查询嵌套值，如 "model.api_key"</li>
 * </ul>
 *
 * <h3>使用方式</h3>
 *静态方法load
 * <pre>{@code
 *   HermesConfig config = HermesConfig.load();
 *   String key   = config.getApiKey();
 *   String model = config.getCurrentModel();
 *   int turns    = config.getMaxTurns();
 * }</pre>
 *
 * @see Constants#getHermesHome() 配置目录解析逻辑
 * @see Constants#DEFAULT_CONFIG_FILE 默认文件名 "config.yaml"
 */
public class HermesConfig {

    private static final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    //配置文件写入的地址
    private final Path configPath;

    //yaml文件的内容被加载到这个Map中，支持嵌套结构
    private Map<String, Object> config;

    private HermesConfig(Path configPath) {
        this.configPath = configPath;
        this.config = new HashMap<>();
    }

    /**
     * 读取默认环境下的配置文件路径
     */
    public static Path getConfigPath() {
        return Constants.getHermesHome().resolve(Constants.DEFAULT_CONFIG_FILE);
    }

    /**
     * 加载配置文件，不存在则创建默认配置
     */
    public static HermesConfig load() throws IOException {
        return load(getConfigPath());
    }

    /** Load configuration from an explicit path, primarily for embedded use and tests. */
    public static HermesConfig load(Path configPath) throws IOException {
        HermesConfig cfg = new HermesConfig(configPath);
        if (Files.exists(configPath)) {
            cfg.config = yamlMapper.readValue(configPath.toFile(), Map.class);
        } else {
            cfg.config = createDefaultConfig();
            cfg.save();
        }
        return cfg;
    }

    /**
     * 创建默认配置
     */
    private static Map<String, Object> createDefaultConfig() {
        Map<String, Object> cfg = new HashMap<>();

        //配置模型
        Map<String, Object> model = new HashMap<>();
        model.put("model", "LongCat-2.0-Preview");
        model.put("base_url", "https://api.longcat.chat/openai");
        model.put("api_key", "");
        model.put("context_window", 32768);
        model.put("max_output_tokens", 4096);
        cfg.put("model", model);

        //配置智能体
        Map<String, Object> agent = new HashMap<>();
        agent.put("max_turns", Constants.DEFAULT_MAX_ITERATIONS);
        agent.put("gateway_timeout", Constants.DEFAULT_TIMEOUT_SECONDS);
        cfg.put("agent", agent);

        //配置工具
        Map<String, Object> tools = new HashMap<>();
        tools.put("enabled", Arrays.asList("terminal", "file_operations"));
        cfg.put("tools", tools);

        Map<String, Object> feiShu = new HashMap<>();
        feiShu.put("appid", "");
        feiShu.put("secret", "");
        feiShu.put("openid", "");
        cfg.put("fei_shu", feiShu);

        return cfg;
    }

    /**
     * 将配置文件保存到磁盘
     */
    public void save() throws IOException {
        Files.createDirectories(configPath.getParent());
        yamlMapper.writeValue(configPath.toFile(), config);
    }

    public String getApiKey() {
        return getFromYml("model.api_key", null);
    }

    public String getBaseUrl() {
        return getFromYml("model.base_url", null);
    }

    public String getCurrentModel() {
        return getFromYml("model.model", null);
    }

    public int getMaxTurns() {
        return getFromYml("agent.max_turns", Constants.DEFAULT_MAX_ITERATIONS);
    }

    /** @deprecated use {@link #getMaxOutputTokens()} */
    @Deprecated
    public int getMaxTokens() {
        return getMaxOutputTokens();
    }

    public int getContextWindow() {
        return getPositiveInt("model.context_window", 32768);
    }

    public int getMaxOutputTokens() {
        Object explicit = getValue("model.max_output_tokens");
        if (explicit instanceof Number number && number.intValue() > 0) {
            return number.intValue();
        }
        return getPositiveInt("model.max_tokens", 4096);
    }

    public double getContextTriggerRatio() {
        return getRatio("context.trigger_ratio", 0.75);
    }

    public double getContextTargetRatio() {
        double trigger = getContextTriggerRatio();
        double target = getRatio("context.target_ratio", 0.55);
        return target < trigger ? target : Math.min(0.55, trigger * 0.75);
    }

    public int getRecentTurns() {
        return getPositiveInt("context.recent_turns", 6);
    }

    public int getContextSafetyTokens() {
        return getPositiveInt("context.safety_tokens", 1024);
    }

    public String getFeiShuAppId() {
        return getFromYml("fei_shu.appid", null);
    }

    public String getFeiShuSecret() {
        return getFromYml("fei_shu.secret", null);
    }
    public String getFeiShuOpenId() {
        return getFromYml("fei_shu.openid", null);
    }

    public int getGatewayTimeout() {
        return getFromYml("agent.gateway_timeout", Constants.DEFAULT_TIMEOUT_SECONDS);
    }

    @SuppressWarnings("unchecked")
    public java.util.List<String> getEnabledTools() {
        Object tools = getFromYml("tools.enabled", null);
        if (tools instanceof java.util.List) {
            return (java.util.List<String>) tools;
        }
        return Arrays.asList("terminal", "file_operations");
    }

    /**
     * 从配置文件中按路径获取数据（支持 "model.api_key" 这种嵌套路径）
     */
    @SuppressWarnings("unchecked")
    private <T> T getFromYml(String path, T defaultValue) {
        String[] parts = path.split("\\.");
        Map<String, Object> current = config;

        for (int i = 0; i < parts.length - 1; i++) {
            Object next = current.get(parts[i]);
            if (!(next instanceof Map)) {
                return defaultValue;
            }
            current = (Map<String, Object>) next;
        }

        Object value = current.get(parts[parts.length - 1]);
        if (value == null) return defaultValue;

        return (T) value;
    }

    /**
     * 获取原始配置 Map（用于高级场景）
     */
    private Object getValue(String path) {
        String[] parts = path.split("\\.");
        Map<String, Object> current = config;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = current.get(parts[i]);
            if (!(next instanceof Map<?, ?> nextMap)) {
                return null;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) nextMap;
            current = typed;
        }
        return current.get(parts[parts.length - 1]);
    }

    private int getPositiveInt(String path, int defaultValue) {
        Object value = getValue(path);
        return value instanceof Number number && number.intValue() > 0
                ? number.intValue() : defaultValue;
    }

    private double getRatio(String path, double defaultValue) {
        Object value = getValue(path);
        if (value instanceof Number number) {
            double ratio = number.doubleValue();
            if (ratio > 0.0 && ratio < 1.0) {
                return ratio;
            }
        }
        return defaultValue;
    }

    public Map<String, Object> getRawConfig() {
        return new HashMap<>(config);
    }
}
