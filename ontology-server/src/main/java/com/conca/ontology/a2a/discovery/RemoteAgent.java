package com.conca.ontology.a2a.discovery;

/**
 * 名单里的一个远端智能体（A2A 协议）。
 *
 * @param name 远端智能体标识（取自 AgentCard.name）
 * @param description 能力描述
 * @param baseUrl 服务根地址，卡片取 &lt;baseUrl&gt;/.well-known/agent-card.json
 * @param auth 由卡片声明推导的鉴权要求；来源未提供安全声明时为 {@link AuthRequirement#UNKNOWN}
 */
public record RemoteAgent(String name, String description, String baseUrl, AuthRequirement auth) {

    public RemoteAgent(String name, String description, String baseUrl) {
        this(name, description, baseUrl, AuthRequirement.UNKNOWN);
    }
}
