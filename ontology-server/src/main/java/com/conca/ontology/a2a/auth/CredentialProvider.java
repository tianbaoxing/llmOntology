package com.conca.ontology.a2a.auth;

import org.springframework.stereotype.Component;

import com.conca.ontology.a2a.config.A2aProperties;
import com.conca.ontology.a2a.discovery.AuthRequirement;
import com.conca.ontology.a2a.discovery.RemoteAgent;

/**
 * 按卡片的鉴权要求为某个远端解析凭证（鉴权要求由卡片推导，不人工配置）。
 * 页面与日志只展示 {@link Credential#kind()} 与 {@link Credential#message()}。
 */
@Component
public class CredentialProvider {

    private final JwtTokenIssuer jwt;

    public CredentialProvider(A2aProperties properties, JwtTokenIssuer jwt) {
        this.jwt = jwt;
    }

    /**
     * @param onBehalfOf 发起调用的平台用户 ID，写入令牌 on_behalf_of；可为 null
     */
    public Credential resolve(RemoteAgent agent, String onBehalfOf) {
        return resolve(agent.name(), agent.auth(), onBehalfOf);
    }

    public Credential resolve(String agentName, AuthRequirement auth, String onBehalfOf) {
        if (auth == null) {
            return Credential.none();
        }
        switch (auth.kind()) {
            case NONE:
                return Credential.none();
            case UNKNOWN:
                // 来源未提供安全声明：不带凭证取卡，由取卡结果判断是否要求鉴权
                return Credential.none();
            case BEARER:
                if (!jwt.enabled()) {
                    return Credential.missing("该智能体要求 JWT 鉴权，平台无法签发令牌：" + jwt.unavailableReason());
                }
                return Credential.bearer(jwt.issue(agentName, auth.scopes(), onBehalfOf));
            default:
                return Credential.unsupported("该智能体要求的鉴权方式平台不支持：" + auth.reason());
        }
    }

    /**
     * 供页面展示：凭证是否就绪。message 在缺失 / 不支持时为原因，其余为 null。
     */
    public record Status(String label, String message) {
        public static final Status NOT_REQUIRED = new Status("未要求", null);
        public static final Status READY = new Status("已配置", null);

        static Status missing(Credential c) {
            return new Status(c.kind() == Credential.Kind.UNSUPPORTED ? "不支持" : "缺失", c.message());
        }
    }

    public Status statusOf(String agentName, AuthRequirement auth) {
        if (auth.kind() == AuthRequirement.Kind.UNKNOWN) {
            return new Status("未解析", "名单来源未提供卡片安全声明，执行连通测试后判断");
        }
        Credential credential = resolve(agentName, auth, null);
        return switch (credential.kind()) {
            case NONE -> Status.NOT_REQUIRED;
            case BEARER -> Status.READY;
            default -> Status.missing(credential);
        };
    }
}
