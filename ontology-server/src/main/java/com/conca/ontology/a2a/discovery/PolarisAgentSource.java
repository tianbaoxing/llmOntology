package com.conca.ontology.a2a.discovery;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 北极星（Polaris）来源：按命名空间列出服务，再逐服务取健康实例。
 * 描述取实例元数据 agent-description，缺失时由 {@link AgentSource#agent} 取远端卡片补齐；
 * 同名多实例按实例 ID 排序取第一个。
 */
@Component
public class PolarisAgentSource implements AgentSource {

    private static final Logger log = LoggerFactory.getLogger(PolarisAgentSource.class);
    private static final String DESCRIPTION_KEY = "agent-description";
    private static final int PAGE_SIZE = 100;
    private static final int OK = 200000;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final DiscoveryProperties properties;

    public PolarisAgentSource(DiscoveryProperties properties) {
        this.properties = properties;
    }

    @Override
    public String id() {
        return DiscoveryProperties.POLARIS_PROVIDER;
    }

    @Override
    public List<RemoteAgent> load() {
        DiscoveryProperties.Polaris polaris = properties.polaris() == null
                ? new DiscoveryProperties.Polaris(null, null, null) : properties.polaris();
        RestClient client = client(polaris);
        String namespace = polaris.namespaceOrDefault();

        List<RemoteAgent> result = new ArrayList<>();
        for (String service : services(client, namespace)) {
            try {
                RemoteAgent agent = firstHealthy(client, polaris, namespace, service);
                if (agent != null) {
                    result.add(agent);
                }
            } catch (Exception e) {
                log.warn("北极星中的智能体 [{}] 取实例失败，已跳过：{}", service, e.getMessage());
            }
        }
        return List.copyOf(result);
    }

    private List<String> services(RestClient client, String namespace) {
        List<String> names = new ArrayList<>();
        for (int offset = 0; ; offset += PAGE_SIZE) {
            JsonNode root = toJson(client.get()
                    .uri("/naming/v1/services?namespace={ns}&limit={limit}&offset={offset}", namespace, PAGE_SIZE,
                            offset)
                    .retrieve().body(String.class));
            check(root, "列出服务");
            JsonNode services = root.path("services");
            int size = 0;
            for (JsonNode service : services) {
                size++;
                names.add(service.path("name").asText());
            }
            if (size < PAGE_SIZE) {
                return names;
            }
        }
    }

    private RemoteAgent firstHealthy(RestClient client, DiscoveryProperties.Polaris polaris, String namespace,
                                     String service) throws Exception {
        JsonNode root = toJson(client.get()
                .uri("/naming/v1/instances?service={service}&namespace={ns}", service, namespace)
                .retrieve().body(String.class));
        check(root, "列出实例");

        List<JsonNode> healthy = new ArrayList<>();
        for (JsonNode instance : root.path("instances")) {
            if (instance.path("healthy").asBoolean() && !instance.path("isolate").asBoolean()) {
                healthy.add(instance);
            }
        }
        if (healthy.isEmpty()) {
            return null;
        }
        healthy.sort(Comparator.comparing(i -> i.path("id").asText()));

        JsonNode instance = healthy.get(0);
        String host = instance.path("host").asText();
        int port = instance.path("port").asInt();
        if (host.isBlank() || port <= 0) {
            log.warn("北极星服务 [{}] 实例缺少地址或端口，已跳过", service);
            return null;
        }
        String baseUrl = polaris.baseUrl().split("://")[0] + "://" + host + ":" + port;
        String description = instance.path("metadata").path(DESCRIPTION_KEY).asText();
        return agent(baseUrl, service, description.isBlank() ? null : description);
    }

    /**
     * 北极星 OpenAPI 响应头是 text/plain;charset=utf-8（body 为 JSON），
     * 直接取 JsonNode 会因 content-type 不匹配导致没有可用的 HttpMessageConverter，故按字符串取回后自行解析。
     */
    private static JsonNode toJson(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException("北极星响应不是合法 JSON：" + e.getMessage(), e);
        }
    }

    private static void check(JsonNode root, String action) {
        if (root == null) {
            throw new IllegalStateException("北极星" + action + "返回空响应");
        }
        int code = root.path("code").asInt();
        if (code != OK) {
            throw new IllegalStateException("北极星" + action + "失败：code=" + code + "，" + root.path("info").asText());
        }
    }

    private RestClient client(DiscoveryProperties.Polaris polaris) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        Duration timeout = Duration.ofMillis(properties.timeoutMsOrDefault());
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        RestClient.Builder builder = RestClient.builder().baseUrl(polaris.baseUrl()).requestFactory(factory);
        if (polaris.token() != null && !polaris.token().isBlank()) {
            builder.defaultHeader("X-Polaris-Token", polaris.token().trim());
        }
        return builder.build();
    }
}
