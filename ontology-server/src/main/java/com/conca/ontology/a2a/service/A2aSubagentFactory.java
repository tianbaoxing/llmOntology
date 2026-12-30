package com.conca.ontology.a2a.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.conca.ontology.a2a.auth.AgentCardFetcher;
import com.conca.ontology.a2a.auth.A2aClientTransportFactory;
import com.conca.ontology.a2a.auth.Credential;
import com.conca.ontology.a2a.auth.CredentialProvider;
import com.conca.ontology.a2a.discovery.AgentDirectory;
import com.conca.ontology.a2a.discovery.RemoteAgent;

import io.a2a.client.config.ClientConfig;
import io.a2a.client.transport.jsonrpc.JSONRPCTransport;
import io.agentscope.core.a2a.agent.A2aAgent;
import io.agentscope.core.a2a.agent.A2aAgentConfig;

/**
 * 名单里的远端智能体以子智能体形态接入主智能体（agent_spawn 委派）：
 * 主智能体装配时按名单快照注册，名单变化后重启生效；
 * 凭证未就绪不影响注册（委派失败时把远端返回的鉴权错误交给模型）；
 * 每次委派新建一个远端实例（取卡 → 带凭证的 JSON-RPC 传输，非流式 message/send）。
 */
@Component
public class A2aSubagentFactory {

    private static final Logger log = LoggerFactory.getLogger(A2aSubagentFactory.class);

    /** harness 内置子智能体名，远端重名时不接入 */
    private static final String BUILTIN_SUBAGENT = "general-purpose";

    private final AgentDirectory directory;
    private final CredentialProvider credentials;
    private final AgentCardFetcher fetcher;
    private final A2aClientTransportFactory transports;

    public A2aSubagentFactory(AgentDirectory directory, CredentialProvider credentials,
            AgentCardFetcher fetcher, A2aClientTransportFactory transports) {
        this.directory = directory;
        this.credentials = credentials;
        this.fetcher = fetcher;
        this.transports = transports;
    }

    /** 名单来源标识（config / none / nacos / consul / polaris），供装配日志说明为什么没接入远端 */
    public String provider() {
        return directory.provider();
    }

    /**
     * 当前名单里的远端全部接入子智能体：凭证未就绪也不拦注册（否则名单里看得见、聊天里却用不了，
     * 且无任何日志）。凭证缺失只在启动日志里点明是哪个远端、缺什么、委派会怎样。
     */
    public List<RemoteAgent> attachable() {
        List<RemoteAgent> remotes = directory.agents().stream()
                .filter(remote -> !BUILTIN_SUBAGENT.equals(remote.name()))
                .toList();
        remotes.forEach(this::warnCredential);
        return remotes;
    }

    /** 凭证缺失/不支持的远端：注册照旧，但必须让运维在启动日志里看到后果 */
    private void warnCredential(RemoteAgent remote) {
        Credential credential = credentials.resolve(remote, null);
        if (credential.kind() != Credential.Kind.MISSING && credential.kind() != Credential.Kind.UNSUPPORTED) {
            return;
        }
        log.warn("[A2A 子智能体] 远端 [{}] 已注册，但要求的鉴权 {} 无凭证可用（{}）："
                        + "委派它会被远端拒绝；请在项目根 .env 配置 A2A_JWT_SECRET 后重启本服务",
                remote.name(), remote.auth().summary(), credential.message());
    }

    /** 取卡失败（不可达 / 鉴权失败等）抛出原因，由 agent_spawn 作为委派失败返回给模型 */
    public A2aAgent create(RemoteAgent remote) {
        AgentCardFetcher.Result result = fetcher.fetch(remote, credentials.resolve(remote, null));
        if (!result.ok()) {
            throw new IllegalStateException(
                    "远端智能体 [" + remote.name() + "] 取卡失败：" + A2aAgentService.messageOf(result));
        }
        return A2aAgent.builder()
                .name(remote.name())
                // 不做单次调用的 running 校验
                .checkRunning(false)
                .agentCard(result.card())
                .a2aAgentConfig(A2aAgentConfig.builder()
                        .withTransport(JSONRPCTransport.class, transports.jsonRpcTransport(remote).config())
                        // 非流式 message/send：流式通道上等不到终止信号
                        .clientConfig(ClientConfig.builder()
                                .setStreaming(false)
                                .setUseClientPreference(true)
                                .build())
                        .build())
                .build();
    }
}
