package com.conca.ontology.a2a.dto;

import com.conca.ontology.a2a.auth.CredentialProvider;
import com.conca.ontology.a2a.discovery.AuthRequirement;
import com.conca.ontology.a2a.discovery.RemoteAgent;

/**
 * 名单里的一个远端智能体（列表行）。
 *
 * @param name 远端标识
 * @param description 能力描述
 * @param baseUrl 服务根地址
 * @param authRequirement 由卡片声明的鉴权要求简述
 * @param credentialStatus 凭证状态：未要求 / 已配置 / 缺失 / 不支持 / 鉴权失败（最近一次连通测试为 401 时）
 * @param credentialMessage 凭证缺失或不支持时的原因；页面展示用，不含凭证内容
 * @param connectivity 最近一次连通测试结果；null = 尚未测试
 */
public record A2aAgentDTO(String name, String description, String baseUrl, String authRequirement,
        String credentialStatus, String credentialMessage, String connectivity) {

    public static final String STATUS_NOT_REQUIRED = "未要求";
    public static final String STATUS_READY = "已配置";
    public static final String STATUS_MISSING = "缺失";
    public static final String STATUS_UNSUPPORTED = "不支持";
    public static final String STATUS_AUTH_FAILED = "鉴权失败";

    public static A2aAgentDTO of(RemoteAgent agent, CredentialProvider credentials, String connectivity) {
        AuthRequirement auth = agent.auth();
        CredentialProvider.Status status = credentials.statusOf(agent.name(), auth);
        String credentialStatus = status.label();
        if (A2aConnectivityDTO.AUTH_FAILED.equals(connectivity)
                && (status == CredentialProvider.Status.READY || auth.kind() == AuthRequirement.Kind.UNKNOWN)) {
            credentialStatus = STATUS_AUTH_FAILED;
        }
        return new A2aAgentDTO(agent.name(), agent.description(), agent.baseUrl(), auth.summary(), credentialStatus,
                status.message(), connectivity);
    }
}
