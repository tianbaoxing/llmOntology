package com.conca.ontology.a2a.discovery;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Consul 来源：catalog 里带指定 tag 的服务即智能体，逐个查健康实例取地址。
 * 描述取实例元数据 agent-description，缺失时由 {@link AgentSource#agent} 取远端卡片补齐。
 * 同名多实例按实例 ID 排序取第一个。
 */
@Component
public class ConsulAgentSource implements AgentSource {

    private static final Logger log = LoggerFactory.getLogger(ConsulAgentSource.class);
    private static final String DESCRIPTION_KEY = "agent-description";

    private final DiscoveryProperties properties;

    public ConsulAgentSource(DiscoveryProperties properties) {
        this.properties = properties;
    }

    @Override
    public String id() {
        return DiscoveryProperties.CONSUL_PROVIDER;
    }

    @Override
    public List<RemoteAgent> load() {
        DiscoveryProperties.Consul consul = properties.consul() == null
                ? new DiscoveryProperties.Consul(null, null, null, null, null, null) : properties.consul();
        RestClient client = client(consul);
        String tag = consul.tagOrDefault();
        Map<String, List<String>> services = client.get().uri("/v1/catalog/services").retrieve()
                .body(new ParameterizedTypeReference<Map<String, List<String>>>() {
                });
        if (services == null || services.isEmpty()) {
            return List.of();
        }

        List<RemoteAgent> result = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : services.entrySet()) {
            List<String> tags = entry.getValue();
            if (tags == null || !tags.contains(tag)) {
                continue;
            }
            try {
                RemoteAgent agent = firstHealthy(client, consul, entry.getKey());
                if (agent != null) {
                    result.add(agent);
                }
            } catch (Exception e) {
                log.warn("Consul 中的智能体 [{}] 取实例失败，已跳过：{}", entry.getKey(), e.getMessage());
            }
        }
        return List.copyOf(result);
    }

    private RemoteAgent firstHealthy(RestClient client, DiscoveryProperties.Consul consul, String service)
            throws Exception {
        String uri = consul.datacenter() == null || consul.datacenter().isBlank()
                ? "/v1/health/service/{name}?passing=true"
                : "/v1/health/service/{name}?passing=true&dc={dc}";
        List<Map<String, Object>> entries = consul.datacenter() == null || consul.datacenter().isBlank()
                ? client.get().uri(uri, service).retrieve().body(new ParameterizedTypeReference<>() {
                })
                : client.get().uri(uri, service, consul.datacenter()).retrieve()
                        .body(new ParameterizedTypeReference<>() {
                        });
        if (entries == null || entries.isEmpty()) {
            return null;
        }
        entries.sort(Comparator.comparing(e -> String.valueOf(serviceOf(e).get("ID"))));

        Map<String, Object> entry = entries.get(0);
        Map<String, Object> instance = serviceOf(entry);
        Map<String, Object> node = mapOf(entry.get("Node"));
        String address = text(instance.get("Address"));
        if (address == null) {
            address = text(node.get("Address"));
        }
        Object port = instance.get("Port");
        if (address == null || !(port instanceof Number)) {
            log.warn("Consul 服务 [{}] 实例缺少地址或端口，已跳过", service);
            return null;
        }
        String baseUrl = consul.baseUrl().split("://")[0] + "://" + address + ":" + ((Number) port).intValue();
        return agent(baseUrl, service, text(mapOf(instance.get("Meta")).get(DESCRIPTION_KEY)));
    }

    private RestClient client(DiscoveryProperties.Consul consul) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        Duration timeout = Duration.ofMillis(properties.timeoutMsOrDefault());
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        RestClient.Builder builder = RestClient.builder().baseUrl(consul.baseUrl()).requestFactory(factory);
        if (consul.token() != null && !consul.token().isBlank()) {
            builder.defaultHeader("X-Consul-Token", consul.token().trim());
        }
        return builder.build();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> serviceOf(Map<String, Object> entry) {
        return mapOf(entry.get("Service"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static String text(Object value) {
        return value instanceof String s && !s.isBlank() ? s : null;
    }
}
