package com.conca.ontology.a2a.service;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import com.conca.ontology.a2a.auth.AgentCardFetcher;
import com.conca.ontology.a2a.auth.Credential;
import com.conca.ontology.a2a.auth.CredentialProvider;
import com.conca.ontology.a2a.discovery.AgentDirectory;
import com.conca.ontology.a2a.discovery.AuthRequirement;
import com.conca.ontology.a2a.discovery.RemoteAgent;
import com.conca.ontology.a2a.dto.A2aAgentCardDTO;
import com.conca.ontology.a2a.dto.A2aAgentDTO;
import com.conca.ontology.a2a.dto.A2aConnectivityDTO;
import com.conca.ontology.a2a.dto.A2aDirectoryDTO;
import com.conca.ontology.shared.web.ApiException;

import io.a2a.spec.AgentCard;

/**
 * A2A 远端智能体查询：名单/状态来自 {@link AgentDirectory}；卡片详情按名单里的地址实时取卡，
 * 按卡片的鉴权要求携带凭证，并把鉴权失败与网络失败区分开（设计文档 5.3 / 5.5）。
 */
@Service
public class A2aAgentService {

    private final AgentDirectory directory;
    private final CredentialProvider credentials;
    private final AgentCardFetcher fetcher;
    /** 智能体名 → 最近一次连通测试结果（重启后清空） */
    private final Map<String, String> lastConnectivity = new ConcurrentHashMap<>();

    public A2aAgentService(AgentDirectory directory, CredentialProvider credentials, AgentCardFetcher fetcher) {
        this.directory = directory;
        this.credentials = credentials;
        this.fetcher = fetcher;
    }

    /** 名单与加载状态（含各智能体的凭证状态与最近一次连通测试结果） */
    public A2aDirectoryDTO directory() {
        return A2aDirectoryDTO.of(directory, credentials, lastConnectivity);
    }

    /** 重新加载名单；失败时返回保留的上一次名单与失败原因 */
    public A2aDirectoryDTO refresh() {
        directory.refresh();
        return directory();
    }

    /** 卡片详情：实时向远端取卡；远端要求鉴权而凭证缺失/无效、或不可达时按类别报错 */
    public A2aAgentCardDTO card(String name, String onBehalfOf) {
        RemoteAgent remote = require(name);
        AgentCardFetcher.Result result = fetcher.fetch(remote, credentials.resolve(remote, onBehalfOf));
        String error = errorOf(remote, result);
        if (error != null) {
            throw new ApiException(502, error);
        }
        return A2aAgentCardDTO.of(result.card());
    }

    /** 连通测试：执行一次取卡并归类；结果记入名单供列表展示 */
    public A2aConnectivityDTO connectivity(String name, String onBehalfOf) {
        RemoteAgent remote = require(name);
        Credential credential = credentials.resolve(remote, onBehalfOf);
        AgentCardFetcher.Result result = fetcher.fetch(remote, credential);
        A2aConnectivityDTO dto = classify(remote, credential, result);
        lastConnectivity.put(name, dto.status());
        return dto;
    }

    private RemoteAgent require(String name) {
        RemoteAgent remote = directory.find(name);
        if (remote == null) {
            throw new ApiException(404, "远端智能体不在当前名单中：" + name);
        }
        return remote;
    }

    /** 取卡失败时的平台提示；成功返回 null */
    private static String errorOf(RemoteAgent remote, AgentCardFetcher.Result result) {
        if (result.ok()) {
            return null;
        }
        return "取卡失败（" + remote.baseUrl() + "）：" + messageOf(result);
    }

    private static String messageOf(AgentCardFetcher.Result result) {
        return switch (result.status()) {
            case UNAUTHORIZED -> result.withCredential() ? "凭证无效，请检查密钥配置（HTTP 401）"
                    : "远端要求鉴权（HTTP 401）";
            case FORBIDDEN -> "无权调用该技能（HTTP 403）";
            default -> result.message();
        };
    }

    private static A2aConnectivityDTO classify(RemoteAgent remote, Credential credential,
            AgentCardFetcher.Result result) {
        Instant now = Instant.now();
        if (result.ok()) {
            AgentCard card = result.card();
            // 以实时取得的卡片为准（两处不一致时以智能体自身卡片为准）
            return new A2aConnectivityDTO(A2aConnectivityDTO.OK,
                    "取卡成功" + (result.withCredential() ? "（已携带凭证）" : ""), AuthRequirement.from(card).summary(),
                    credentialStatusOf(credential, remote.auth()), result.httpStatus(), now, result.withCredential());
        }
        String status;
        String message;
        switch (result.status()) {
            case UNAUTHORIZED:
                if (credential.kind() == Credential.Kind.MISSING) {
                    status = A2aConnectivityDTO.CREDENTIAL_MISSING;
                    message = "该智能体要求鉴权，平台未配置凭证：" + credential.message();
                } else {
                    status = A2aConnectivityDTO.AUTH_FAILED;
                    message = "凭证无效，请检查密钥配置（HTTP 401）";
                }
                break;
            case FORBIDDEN:
                status = A2aConnectivityDTO.FORBIDDEN;
                message = "无权调用该技能（HTTP 403）";
                break;
            case UNREACHABLE:
                status = A2aConnectivityDTO.UNREACHABLE;
                message = result.message();
                break;
            default:
                status = A2aConnectivityDTO.ERROR;
                message = result.message();
        }
        if (remote.auth().kind() == AuthRequirement.Kind.UNSUPPORTED) {
            status = A2aConnectivityDTO.UNSUPPORTED;
            message = credential.message();
        }
        return new A2aConnectivityDTO(status, message, remote.auth().summary(),
                credentialStatusOf(credential, remote.auth()), result.httpStatus(), now, result.withCredential());
    }

    private static String credentialStatusOf(Credential credential, AuthRequirement auth) {
        return switch (credential.kind()) {
            case NONE -> auth.kind() == AuthRequirement.Kind.UNKNOWN ? "未解析" : A2aAgentDTO.STATUS_NOT_REQUIRED;
            case BEARER -> A2aAgentDTO.STATUS_READY;
            case MISSING -> A2aAgentDTO.STATUS_MISSING;
            default -> A2aAgentDTO.STATUS_UNSUPPORTED;
        };
    }
}
