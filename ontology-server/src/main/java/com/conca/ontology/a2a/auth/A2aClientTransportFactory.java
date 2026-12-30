package com.conca.ontology.a2a.auth;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.conca.ontology.a2a.discovery.RemoteAgent;

import io.a2a.client.transport.jsonrpc.JSONRPCTransport;
import io.a2a.client.transport.jsonrpc.JSONRPCTransportConfigBuilder;
import io.a2a.client.transport.spi.ClientTransportConfig;
import io.a2a.client.transport.spi.interceptors.ClientCallContext;
import io.a2a.client.transport.spi.interceptors.ClientCallInterceptor;
import io.a2a.client.transport.spi.interceptors.PayloadAndHeaders;

/**
 * 为每个远端创建带凭证注入的 JSON-RPC 传输层配置，供 AgentScope A2A 客户端（A2aAgentConfig）使用。
 * 凭证在每次调用时解析：令牌到期自动重签。
 *
 * @author tianbaoxing
 * @date 2026-12-30
 */
@Component
public class A2aClientTransportFactory {

    /** 放入 {@link ClientCallContext} 状态的键：发起本次调用的平台用户 ID，写入令牌 on_behalf_of */
    public static final String ON_BEHALF_OF = "a2a.onBehalfOf";

    private final CredentialProvider credentials;

    public A2aClientTransportFactory(CredentialProvider credentials) {
        this.credentials = credentials;
    }

    /** 出站调用所需信息：传输层配置 + 用于构建 A2aAgentConfig 的卡片 */
    public record Transport(ClientTransportConfig<JSONRPCTransport> config, String agentName) {
    }

    public Transport jsonRpcTransport(RemoteAgent agent) {
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object params, Map<String, String> headers,
                    io.a2a.spec.AgentCard card, ClientCallContext context) {
                Object onBehalfOf = context == null ? null : context.getState().get(ON_BEHALF_OF);
                Credential credential = credentials.resolve(agent, onBehalfOf == null ? null : onBehalfOf.toString());
                if (!credential.sendable() && credential.kind() != Credential.Kind.NONE) {
                    throw new IllegalStateException(credential.message());
                }
                Map<String, String> sent = new LinkedHashMap<>(headers);
                sent.putAll(credential.headers());
                return new PayloadAndHeaders(params, sent);
            }
        };
        return new Transport(new JSONRPCTransportConfigBuilder().addInterceptor(interceptor).build(), agent.name());
    }

    /** 当前平台能否调用该远端（凭证缺失 / 鉴权方式不支持时为 false，原因见 message） */
    public Credential check(RemoteAgent agent) {
        return credentials.resolve(agent, null);
    }
}
