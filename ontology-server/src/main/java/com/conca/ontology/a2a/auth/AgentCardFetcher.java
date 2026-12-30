package com.conca.ontology.a2a.auth;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.conca.ontology.a2a.discovery.DiscoveryProperties;
import com.conca.ontology.a2a.discovery.RemoteAgent;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.a2a.spec.AgentCard;

/**
 * 统一取卡入口：GET &lt;base-url&gt;/.well-known/agent-card.json，并把结果归类
 * （成功 / 401 / 403 / 不可达 / 其他错误）。匿名取卡 401 且本地有凭证时带凭证重试一次。
 * 不使用 SDK 自带的解析器，因为它把所有非 2xx 都抛成同一种异常、拿不到状态码，且没有超时。
 */
@Component
public class AgentCardFetcher {

    private static final Logger log = LoggerFactory.getLogger(AgentCardFetcher.class);
    public static final String CARD_PATH = "/.well-known/agent-card.json";

    /** 取卡结果；card 非 null 当且仅当 status 为 OK */
    public record Result(Status status, int httpStatus, AgentCard card, String message, boolean withCredential) {
        public boolean ok() {
            return status == Status.OK;
        }
    }

    public enum Status {
        OK, UNAUTHORIZED, FORBIDDEN, UNREACHABLE, ERROR
    }

    private final HttpClient http;
    private final long timeoutMs;
    private final ObjectMapper mapper;

    public AgentCardFetcher(DiscoveryProperties properties, ObjectMapper mapper) {
        this.timeoutMs = properties.timeoutMsOrDefault();
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(timeoutMs)).build();
        this.mapper = mapper;
    }

    /**
     * 按设计文档 5.3 的策略取卡：先匿名；401 且本地有凭证时带凭证重试一次。
     */
    public Result fetch(RemoteAgent agent, Credential credential) {
        Result anonymous = fetch(agent.baseUrl(), Credential.none());
        if (anonymous.status() == Status.UNAUTHORIZED && credential.sendable()) {
            return fetch(agent.baseUrl(), credential);
        }
        return anonymous;
    }

    public Result fetch(String baseUrl, Credential credential) {
        String url = trimSlash(baseUrl) + CARD_PATH;
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(timeoutMs)).GET();
        credential.headers().forEach(request::header);
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return classify(response.statusCode(), response.body(), credential);
        } catch (IOException e) {
            log.warn("[A2A 取卡] {} 不可达：{}", url, e.getMessage());
            return new Result(Status.UNREACHABLE, 0, null, "远端不可达：" + e.getMessage(), credential.sendable());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(Status.UNREACHABLE, 0, null, "取卡被中断", credential.sendable());
        }
    }

    private Result classify(int status, String body, Credential credential) {
        boolean withCredential = credential.sendable();
        if (status == 200) {
            try {
                AgentCard card = mapper.readValue(body, AgentCard.class);
                return new Result(Status.OK, status, card, null, withCredential);
            } catch (Exception e) {
                return new Result(Status.ERROR, status, null, "卡片不是合法的 Agent Card JSON：" + e.getMessage(),
                        withCredential);
            }
        }
        if (status == 401) {
            return new Result(Status.UNAUTHORIZED, status, null, "远端要求鉴权（HTTP 401）", withCredential);
        }
        if (status == 403) {
            return new Result(Status.FORBIDDEN, status, null, "远端拒绝访问（HTTP 403）", withCredential);
        }
        String message = "远端返回 HTTP " + status + (status >= 500 ? "，远端处理失败" : "");
        log.warn("[A2A 取卡] {}", message);
        return new Result(Status.ERROR, status, null, message, withCredential);
    }

    private static String trimSlash(String baseUrl) {
        String url = baseUrl.trim();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
