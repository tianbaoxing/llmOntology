package com.conca.ontology.a2a.discovery;

import java.util.List;

import io.a2a.spec.AgentCard;
import io.agentscope.core.a2a.agent.card.WellKnownAgentCardResolver;

/**
 * 远端智能体名单来源插件：每个实现负责从一处（配置文件、某个注册中心）取出一份名单。
 * 由 app.a2a.discovery.provider 按 {@link #id()} 选中，新增来源只需新增一个实现并交给 Spring 管理。
 */
public interface AgentSource {

    /** 插件标识，即 app.a2a.discovery.provider 的取值 */
    String id();

    /** 取当前名单；抛异常表示本次来源不可用 */
    List<RemoteAgent> load() throws Exception;

    /** 名单是否会变化（true 时 AgentDirectory 会按 cache-seconds 定时刷新） */
    default boolean refreshable() {
        return true;
    }

    /** 注册中心只给地址和可选的描述；描述缺失时取远端卡片补齐 */
    default RemoteAgent agent(String baseUrl, String name, String description) throws Exception {
        if (description != null && !description.isBlank()) {
            return new RemoteAgent(name, description, baseUrl);
        }
        AgentCard card = WellKnownAgentCardResolver.builder().baseUrl(baseUrl).build().getAgentCard(null);
        return new RemoteAgent(name, card.description(), baseUrl);
    }
}
