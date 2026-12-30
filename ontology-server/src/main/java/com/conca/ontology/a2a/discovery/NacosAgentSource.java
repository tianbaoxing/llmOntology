package com.conca.ontology.a2a.discovery;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.alibaba.nacos.api.ai.model.a2a.AgentCardDetailInfo;

import com.conca.ontology.a2a.auth.AgentCardFetcher;
import com.conca.ontology.a2a.auth.Credential;

/**
 * Nacos 来源：列出分组内的服务（&lt;agent 名&gt;::&lt;版本&gt;）→ 只保留有健康实例的、按 agent 名去重
 * → 按 agent 名取注册中心卡片里的描述、url 与安全声明（securitySchemes / security，据此推导鉴权要求）。
 * 注册中心卡片没有安全声明时（同名同版本重复注册不会覆盖存量卡片，存量卡片可能是旧版本），
 * 匿名取一次远端实时卡片再判断；实时取卡失败则沿用注册中心卡片的结果。
 * 列不出服务视为本次失败，单个智能体取卡失败只跳过它。
 */
@Component
public class NacosAgentSource implements AgentSource {

    private static final Logger log = LoggerFactory.getLogger(NacosAgentSource.class);

    private final DiscoveryProperties properties;
    private final NacosAiClient client;
    private final AgentCardFetcher fetcher;

    public NacosAgentSource(DiscoveryProperties properties, NacosAiClient client, AgentCardFetcher fetcher) {
        this.properties = properties;
        this.client = client;
        this.fetcher = fetcher;
    }

    @Override
    public String id() {
        return DiscoveryProperties.NACOS_PROVIDER;
    }

    @Override
    public List<RemoteAgent> load() throws Exception {
        String group = properties.nacos() == null ? DiscoveryProperties.Nacos.DEFAULT_GROUP
                : properties.nacos().groupOrDefault();
        TreeSet<String> names = new TreeSet<>();
        for (String service : client.listServices(group)) {
            if (!client.selectHealthyInstances(service, group).isEmpty()) {
                names.add(agentNameOf(service));
            }
        }

        List<RemoteAgent> result = new ArrayList<>();
        for (String name : names) {
            try {
                AgentCardDetailInfo card = client.getAgentCard(name);
                String baseUrl = baseUrlOf(card.getUrl());
                if (baseUrl == null) {
                    log.warn("Nacos 中的智能体 [{}] 卡片缺少可用 url，已跳过：{}", name, card.getUrl());
                    continue;
                }
                AuthRequirement registryAuth = AuthRequirement.ofNacos(card.getSecuritySchemes(), card.getSecurity());
                AuthRequirement auth = registryAuth;
                String source = "注册中心卡片";
                if (registryAuth.kind() == AuthRequirement.Kind.NONE) {
                    AgentCardFetcher.Result live = fetcher.fetch(baseUrl, Credential.none());
                    if (live.ok()) {
                        auth = AuthRequirement.from(live.card());
                        source = "远端实时卡片";
                    } else {
                        log.warn("[Nacos 发现] 智能体 [{}] 注册中心卡片无安全声明，且实时取卡失败（{}），按注册中心卡片处理",
                                name, live.message());
                    }
                }
                result.add(new RemoteAgent(name, card.getDescription(), baseUrl, auth));
                log.info("[Nacos 发现] 智能体 [{}] 已加入名单：baseUrl={}（卡片 url={}），description={}，鉴权要求={}（来源={}）",
                        name, baseUrl, card.getUrl(), card.getDescription(), auth.summary(), source);
            } catch (Exception e) {
                log.warn("Nacos 中的智能体 [{}] 取卡片失败，已跳过：{}", name, e.getMessage());
            }
        }
        return List.copyOf(result);
    }

    /** 端点以 &quot;agent 名::版本&quot; 注册为命名服务，同一 agent 的多个版本归并为一个 agent 名 */
    private static String agentNameOf(String service) {
        int cut = service.indexOf("::");
        return cut < 0 ? service : service.substring(0, cut);
    }

    /** 只保留 scheme://host:port，卡片 url 若带路径（如 JSON-RPC 端点）一律去掉 */
    private static String baseUrlOf(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        java.net.URI uri = java.net.URI.create(url.trim());
        if (uri.getScheme() == null || uri.getRawAuthority() == null) {
            return null;
        }
        return uri.getScheme() + "://" + uri.getRawAuthority();
    }
}
