package com.conca.ontology.a2a.discovery;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 远端智能体名单来源配置（application.yml: app.a2a.discovery 节）。
 *
 * @param provider 名单来源插件：config（读 app.a2a.agents，默认）| none | nacos | consul | polaris，
 *                 具体可选值由容器里的 {@link AgentSource} 决定；none = 不加载远端智能体
 * @param cacheSeconds 名单刷新周期（秒），只对可刷新的插件生效
 * @param timeoutMs 单次注册中心调用的超时（毫秒）
 * @param nacos Nacos 连接配置
 * @param consul Consul 连接配置
 * @param polaris 北极星连接配置
 */
@ConfigurationProperties(prefix = "app.a2a.discovery")
public record DiscoveryProperties(
        String provider,
        Integer cacheSeconds,
        Integer timeoutMs,
        Nacos nacos,
        Consul consul,
        Polaris polaris) {

    public static final String CONFIG_PROVIDER = "config";
    public static final String NONE_PROVIDER = "none";
    public static final String NACOS_PROVIDER = "nacos";
    public static final String CONSUL_PROVIDER = "consul";
    public static final String POLARIS_PROVIDER = "polaris";

    private static final int DEFAULT_CACHE_SECONDS = 30;
    private static final long DEFAULT_TIMEOUT_MS = 20000L;

    /** 未配置 provider 时按 config 处理 */
    public String providerOrDefault() {
        return provider == null || provider.isBlank() ? CONFIG_PROVIDER : provider.trim().toLowerCase();
    }

    public long cacheSecondsOrDefault() {
        return cacheSeconds == null || cacheSeconds <= 0 ? DEFAULT_CACHE_SECONDS : cacheSeconds;
    }

    public long timeoutMsOrDefault() {
        return timeoutMs == null || timeoutMs <= 0 ? DEFAULT_TIMEOUT_MS : timeoutMs;
    }

    /**
     * Nacos 连接配置；客户端只走 gRPC（server-addr 端口 + 1000，默认 9848）。
     *
     * @param group 注册中心里存放智能体端点的分组名，留空取 {@link #DEFAULT_GROUP}
     */
    public record Nacos(String serverAddr, String namespace, String username, String password,
                        String accessKey, String secretKey, String group) {

        public static final String DEFAULT_GROUP = "agent-endpoints";

        public String groupOrDefault() {
            return group == null || group.isBlank() ? DEFAULT_GROUP : group.trim();
        }
    }

    /**
     * Consul 连接配置（HTTP API）。
     *
     * @param tag 只认带该 tag 的服务，留空表示不按 tag 过滤
     * @param datacenter 数据中心，留空用 Consul 默认
     */
    public record Consul(String scheme, String host, Integer port, String token, String tag, String datacenter) {

        public static final String DEFAULT_TAG = "agent";

        public String baseUrl() {
            String s = scheme == null || scheme.isBlank() ? "http" : scheme.trim();
            String h = host == null || host.isBlank() ? "127.0.0.1" : host.trim();
            return s + "://" + h + ":" + (port == null || port <= 0 ? 8500 : port);
        }

        public String tagOrDefault() {
            return tag == null || tag.isBlank() ? DEFAULT_TAG : tag.trim();
        }
    }

    /**
     * 北极星（Polaris）连接配置（HTTP OpenAPI）。
     *
     * @param serverAddr HTTP 端口地址（不是 gRPC 端口），如 127.0.0.1:8090
     * @param namespace 服务所在命名空间，留空取 default
     */
    public record Polaris(String serverAddr, String token, String namespace) {

        public static final String DEFAULT_NAMESPACE = "default";

        public String baseUrl() {
            String addr = serverAddr == null || serverAddr.isBlank() ? "127.0.0.1:8090" : serverAddr.trim();
            return addr.startsWith("http") ? addr : "http://" + addr;
        }

        public String namespaceOrDefault() {
            return namespace == null || namespace.isBlank() ? DEFAULT_NAMESPACE : namespace.trim();
        }
    }
}
