package com.conca.ontology.a2a.discovery;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.conca.ontology.a2a.auth.AgentCardFetcher;
import com.conca.ontology.a2a.auth.Credential;
import com.conca.ontology.a2a.config.A2aProperties;

import io.a2a.spec.AgentCard;

/**
 * 配置来源：读 application.yml 的 app.a2a.agents。
 * 只配 base-url，名称、描述与鉴权要求取自各远端的 AgentCard（匿名取卡）；单个远端取卡失败（未启动）只跳过它。
 * 不参与定时刷新（地址清单启动后不变），页面手动刷新会重新取卡，用于远端后启动的场景。
 */
@Component
public class ConfigAgentSource implements AgentSource {

    private static final Logger log = LoggerFactory.getLogger(ConfigAgentSource.class);

    private final A2aProperties properties;
    private final AgentCardFetcher fetcher;

    public ConfigAgentSource(A2aProperties properties, AgentCardFetcher fetcher) {
        this.properties = properties;
        this.fetcher = fetcher;
    }

    @Override
    public String id() {
        return DiscoveryProperties.CONFIG_PROVIDER;
    }

    @Override
    public boolean refreshable() {
        return false;
    }

    @Override
    public List<RemoteAgent> load() {
        List<RemoteAgent> result = new ArrayList<>();
        for (A2aProperties.Endpoint endpoint : properties.agents()) {
            if (endpoint.baseUrl() == null || endpoint.baseUrl().isBlank()) {
                continue;
            }
            String baseUrl = endpoint.baseUrl().trim();
            AgentCardFetcher.Result fetched = fetcher.fetch(baseUrl, Credential.none());
            if (fetched.card() == null) {
                log.warn("A2A 远端智能体 [{}] 取卡片失败，已跳过（远端需处于启动状态）：{}", baseUrl, fetched.message());
                continue;
            }
            AgentCard card = fetched.card();
            result.add(new RemoteAgent(card.name(), card.description(), baseUrl, AuthRequirement.from(card)));
        }
        return List.copyOf(result);
    }
}
