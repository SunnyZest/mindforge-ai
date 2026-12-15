package com.zest.mindforgeai.client.ai.transport;

import com.zest.mindforgeai.common.properties.AiServiceProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.*;

/**
 * Java → Python AI 服务的四套 RestClient。
 * 超时预算不同，不能共用一个：主链路等模型生成，状态探测/邀约/配置必须是短超时。
 */
@Component
public class AiRestClients {

    private final RestClient main;
    private final RestClient probe;
    private final RestClient invitation;
    private final RestClient config;

    public AiRestClients(AiServiceProperties properties) {
        this.main = build(properties, properties.getConnectTimeout(), properties.getReadTimeout());
        this.probe = build(properties, PROBE_CONNECT_TIMEOUT, PROBE_READ_TIMEOUT);
        this.invitation = build(properties, INVITATION_CONNECT_TIMEOUT, INVITATION_READ_TIMEOUT);
        this.config = build(properties, CONFIG_CONNECT_TIMEOUT, CONFIG_READ_TIMEOUT);
    }

    private RestClient build(AiServiceProperties properties, Duration connectTimeout, Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) connectTimeout.toMillis());
        factory.setReadTimeout((int) readTimeout.toMillis());
        return RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HEADER_SERVICE_TOKEN, properties.getServiceToken())
                .build();
    }

    public RestClient main() {
        return main;
    }

    public RestClient probe() {
        return probe;
    }

    public RestClient invitation() {
        return invitation;
    }

    public RestClient config() {
        return config;
    }
}