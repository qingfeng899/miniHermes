package com.skcto.hermes.http;

import com.skcto.hermes.config.HermesConfig;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;

import java.util.concurrent.TimeUnit;

import static org.slf4j.LoggerFactory.getLogger;

public class ModelClient {

    private static final Logger logger = getLogger(ModelClient.class);
    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    private final HermesConfig config;
    private final OkHttpClient httpClient;

    public ModelClient(HermesConfig config) {
        this.config = config;
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(60, TimeUnit.SECONDS)
                .readTimeout(config.getGatewayTimeout(), TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build();
    }
}
