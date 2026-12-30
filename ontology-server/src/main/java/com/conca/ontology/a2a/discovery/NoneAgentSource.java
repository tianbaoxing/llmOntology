package com.conca.ontology.a2a.discovery;

import java.util.List;

import org.springframework.stereotype.Component;

/**
 * 空来源：provider=none 时名单恒为空。
 * 用于不需要远端智能体或离线调试的场景：不访问任何注册中心，不报错、也不定时刷新。
 */
@Component
public class NoneAgentSource implements AgentSource {

    @Override
    public String id() {
        return DiscoveryProperties.NONE_PROVIDER;
    }

    @Override
    public boolean refreshable() {
        return false;
    }

    @Override
    public List<RemoteAgent> load() {
        return List.of();
    }
}
