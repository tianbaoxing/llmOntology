package com.conca.ontology.a2a.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * A2A 远端智能体配置（application.yml: app.a2a 节）。
 * 名单来源的连接配置见 {@link com.conca.ontology.a2a.discovery.DiscoveryProperties}（app.a2a.discovery）。
 *
 * @param agents 配置来源（provider=config）使用的远端地址清单
 * @param jwtSecret 调用要求 JWT 鉴权的远端时使用的共享密钥（HS256），与被调用方启动日志打印的值一致；为空则无法调用此类远端
 */
@ConfigurationProperties(prefix = "app.a2a")
public record A2aProperties(List<Endpoint> agents, String jwtSecret) {

    public A2aProperties {
        agents = agents == null ? List.of() : List.copyOf(agents);
    }

    /**
     * 远端智能体地址：只配 base-url，名称与能力描述不在此配置，
     * 加载时取自 &lt;base-url&gt;/.well-known/agent-card.json。
     */
    public record Endpoint(String baseUrl) {
    }
}
