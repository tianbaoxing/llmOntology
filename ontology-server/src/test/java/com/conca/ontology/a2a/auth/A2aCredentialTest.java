package com.conca.ontology.a2a.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.spec.SecretKeySpec;

import org.jose4j.jwa.AlgorithmConstraints;
import org.jose4j.jws.JsonWebSignature;
import org.jose4j.jwt.JwtClaims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.conca.ontology.a2a.config.A2aProperties;
import com.conca.ontology.a2a.discovery.AuthRequirement;
import com.conca.ontology.a2a.discovery.DiscoveryProperties;
import com.conca.ontology.a2a.discovery.RemoteAgent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import io.a2a.client.transport.spi.interceptors.ClientCallContext;
import io.a2a.spec.AgentCard;

/**
 * 调用方凭证链路：卡片推导鉴权要求 → 解析凭证 → 签发 JWT → 取卡 / 出站请求携带凭证。
 */
class A2aCredentialTest {

    static final String SECRET = "test-shared-secret-0123456789abcdef";

    static final String CARD_JSON = """
            {
              "name": "loan-agent", "description": "贷款智能体", "url": "http://127.0.0.1:0/",
              "version": "1.0.0", "protocolVersion": "0.3.0",
              "capabilities": {"streaming": false, "pushNotifications": false, "stateTransitionHistory": false},
              "defaultInputModes": ["text/plain"], "defaultOutputModes": ["text/plain"],
              "skills": [],
              "securitySchemes": {"bearerAuth": {"type": "http", "scheme": "bearer", "bearerFormat": "JWT"}},
              "security": [{"bearerAuth": []}]
            }
            """;

    static final AuthRequirement BEARER = AuthRequirement.of(Map.of("bearerAuth", scheme("type", "http", "scheme", "bearer")),
            List.of(Map.of("bearerAuth", List.of())));

    static CredentialProvider providerOf(String secret) {
        A2aProperties properties = new A2aProperties(List.of(), secret);
        return new CredentialProvider(properties, new JwtTokenIssuer(properties));
    }

    static Map<String, Object> scheme(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    // ---------------- 卡片 → 鉴权要求 ----------------

    @Test
    void requirement_noneWhenSecurityAbsent() {
        assertEquals(AuthRequirement.Kind.NONE, AuthRequirement.of(Map.of(), null).kind());
        assertEquals(AuthRequirement.Kind.NONE, AuthRequirement.of(Map.of(), List.of()).kind());
    }

    @Test
    void requirement_bearerWithScopes() {
        AuthRequirement r = AuthRequirement.of(Map.of("bearerAuth", scheme("type", "http", "scheme", "bearer")),
                List.of(Map.of("bearerAuth", List.of("loan-query"))));
        assertEquals(AuthRequirement.Kind.BEARER, r.kind());
        assertEquals("bearerAuth", r.schemeName());
        assertEquals(List.of("loan-query"), r.scopes());
        assertTrue(r.required());
    }

    @Test
    void requirement_apiKeyIsUnsupported() {
        AuthRequirement r = AuthRequirement.of(Map.of("k", scheme("type", "apiKey", "in", "header", "name", "X-Api-Key")),
                List.of(Map.of("k", List.of())));
        assertEquals(AuthRequirement.Kind.UNSUPPORTED, r.kind());
        assertFalse(r.required());
    }

    @Test
    void requirement_unsupportedSchemes() {
        AuthRequirement r = AuthRequirement.of(Map.of("oauth", scheme("type", "oauth2")),
                List.of(Map.of("oauth", List.of())));
        assertEquals(AuthRequirement.Kind.UNSUPPORTED, r.kind());
        assertTrue(r.reason().contains("oauth"));
        assertFalse(r.required());
    }

    @Test
    void requirement_firstSupportedGroupWins() {
        Map<String, Map<String, Object>> schemes = Map.of("oauth", scheme("type", "oauth2"),
                "bearerAuth", scheme("type", "http", "scheme", "bearer"));
        AuthRequirement r = AuthRequirement.of(schemes,
                List.of(Map.of("oauth", List.of()), Map.of("bearerAuth", List.of())));
        assertEquals(AuthRequirement.Kind.BEARER, r.kind());
    }

    @Test
    void requirement_fromLiveCard() throws Exception {
        AgentCard card = new ObjectMapper().readValue(CARD_JSON, AgentCard.class);
        AuthRequirement r = AuthRequirement.from(card);
        assertEquals(AuthRequirement.Kind.BEARER, r.kind());
        assertEquals("JWT Bearer（bearerAuth）", r.summary());
    }

    // ---------------- 签发与解析 ----------------

    @Test
    void jwt_claimsAndSignature() throws Exception {
        String token = new JwtTokenIssuer(new A2aProperties(List.of(), SECRET)).issue("loan-agent", List.of("loan-query"),
                "user-1");
        JsonWebSignature jws = new JsonWebSignature();
        jws.setCompactSerialization(token);
        assertNull(jws.getKeyIdHeaderValue());
        jws.setKey(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HMACSHA256"));
        jws.setAlgorithmConstraints(new AlgorithmConstraints(AlgorithmConstraints.ConstraintType.PERMIT, "HS256"));
        assertTrue(jws.verifySignature());
        JwtClaims claims = JwtClaims.parse(jws.getPayload());
        assertEquals("ontology-server", claims.getIssuer());
        assertEquals("ontology-server", claims.getSubject());
        assertEquals(List.of("loan-agent"), claims.getAudience());
        assertEquals("loan-query", claims.getStringClaimValue("scope"));
        assertEquals("user-1", claims.getStringClaimValue("on_behalf_of"));
        assertNotNull(claims.getExpirationTime());
        assertNotNull(claims.getJwtId());
    }

    @Test
    void jwt_cacheReusesToken() {
        JwtTokenIssuer issuer = new JwtTokenIssuer(new A2aProperties(List.of(), SECRET));
        assertEquals(issuer.issue("loan-agent", List.of(), null), issuer.issue("loan-agent", List.of(), null));
    }

    @Test
    void jwt_disabledWithoutSecret() {
        assertFalse(new JwtTokenIssuer(new A2aProperties(List.of(), null)).enabled());
        assertFalse(new JwtTokenIssuer(new A2aProperties(List.of(), "")).enabled());
    }

    /** 密钥短于 32 字节时 HS256 无法签名：按未配置处理，返回原因而不是抛异常打挂启动 */
    @Test
    void jwt_disabledWhenSecretTooShort() {
        JwtTokenIssuer issuer = new JwtTokenIssuer(new A2aProperties(List.of(), "abcd"));
        assertFalse(issuer.enabled());
        assertTrue(issuer.unavailableReason().contains("32"));
        Credential c = providerOf("abcd").resolve("loan-agent", BEARER, null);
        assertEquals(Credential.Kind.MISSING, c.kind());
        assertFalse(c.sendable());
        assertTrue(c.message().contains("32"));
    }

    // ---------------- 凭证解析 ----------------

    @Test
    void credential_bearerWhenSecretConfigured() {
        Credential c = providerOf(SECRET).resolve("loan-agent", BEARER, null);
        assertEquals(Credential.Kind.BEARER, c.kind());
        assertTrue(c.headers().get("Authorization").startsWith("Bearer "));
    }

    @Test
    void credential_missingWhenSecretAbsent() {
        Credential c = providerOf(null).resolve("loan-agent", BEARER, null);
        assertEquals(Credential.Kind.MISSING, c.kind());
        assertFalse(c.sendable());
        assertTrue(c.message().contains("A2A_JWT_SECRET"));
    }

    @Test
    void credential_unsupported() {
        Credential c = providerOf(SECRET).resolve("loan-agent",
                AuthRequirement.of(Map.of("oauth", scheme("type", "oauth2")), List.of(Map.of("oauth", List.of()))),
                null);
        assertEquals(Credential.Kind.UNSUPPORTED, c.kind());
    }

    @Test
    void credential_noneAndUnknown() {
        assertEquals(Credential.Kind.NONE, providerOf(null).resolve("x", AuthRequirement.NONE, null).kind());
        assertEquals(Credential.Kind.NONE, providerOf(null).resolve("x", AuthRequirement.UNKNOWN, null).kind());
        assertEquals("未解析", providerOf(null).statusOf("x", AuthRequirement.UNKNOWN).label());
    }

    // ---------------- 出站拦截器 ----------------

    @Test
    void transportInterceptor_injectsAuthorization() throws Exception {
        RemoteAgent agent = new RemoteAgent("loan-agent", "", "http://127.0.0.1:3011", BEARER);
        A2aClientTransportFactory.Transport transport = new A2aClientTransportFactory(providerOf(SECRET))
                .jsonRpcTransport(agent);
        var interceptors = transport.config().getInterceptors();
        assertEquals(1, interceptors.size());
        var result = interceptors.get(0).intercept("message/send", "{}", Map.of("Content-Type", "application/json"),
                null, new ClientCallContext(Map.of(A2aClientTransportFactory.ON_BEHALF_OF, "user-9"), Map.of()));
        assertEquals("{}", result.getPayload());
        assertEquals("application/json", result.getHeaders().get("Content-Type"));
        assertTrue(result.getHeaders().get("Authorization").startsWith("Bearer "));
        // 解析出的令牌里带上了用户
        String token = result.getHeaders().get("Authorization").substring("Bearer ".length());
        JsonWebSignature jws = new JsonWebSignature();
        jws.setCompactSerialization(token);
        assertTrue(jws.getUnverifiedPayload().contains("\"on_behalf_of\":\"user-9\""));
    }

    // ---------------- 取卡分类 ----------------

    static HttpServer server;
    static final java.util.concurrent.atomic.AtomicReference<String> lastAuthorization = new java.util.concurrent.atomic.AtomicReference<>();

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    static String startServer(int anonymousStatus, String requiredToken) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(AgentCardFetcher.CARD_PATH, exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            lastAuthorization.set(auth);
            boolean authenticated = requiredToken != null && requiredToken.equals(auth);
            int status = anonymousStatus == 401 && !authenticated ? 401 : 200;
            byte[] body = (status == 200 ? CARD_JSON : "{\"error\":\"unauthorized\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void fetcher_classifiesStatuses() throws IOException {
        AgentCardFetcher fetcher = new AgentCardFetcher(new DiscoveryProperties(null, null, 2000, null, null, null),
                new ObjectMapper());
        String base = startServer(200, null);
        AgentCardFetcher.Result ok = fetcher.fetch(base, Credential.none());
        assertEquals(AgentCardFetcher.Status.OK, ok.status());
        assertNotNull(ok.card());
        assertFalse(ok.withCredential());
        server.stop(0);

        String guarded = startServer(401, "Bearer good");
        AgentCardFetcher.Result anonymous = fetcher.fetch(guarded, Credential.none());
        assertEquals(AgentCardFetcher.Status.UNAUTHORIZED, anonymous.status());
        assertNull(anonymous.card());
        AgentCardFetcher.Result withCredential = fetcher.fetch(guarded, Credential.bearer("good"));
        assertEquals(AgentCardFetcher.Status.OK, withCredential.status());
        assertTrue(withCredential.withCredential());
    }

    @Test
    void fetcher_errorAndUnreachable() throws IOException {
        AgentCardFetcher fetcher = new AgentCardFetcher(new DiscoveryProperties(null, null, 500, null, null, null),
                new ObjectMapper());
        assertEquals(AgentCardFetcher.Status.UNREACHABLE, fetcher.fetch("http://127.0.0.1:1", Credential.none())
                .status());
        java.util.concurrent.atomic.AtomicInteger status = new java.util.concurrent.atomic.AtomicInteger(500);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(AgentCardFetcher.CARD_PATH, exchange -> {
            byte[] body = "{\"error\":\"boom\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        AgentCardFetcher.Result error = fetcher.fetch(base, Credential.none());
        assertEquals(AgentCardFetcher.Status.ERROR, error.status());
        assertTrue(error.message().contains("500"));
        status.set(403);
        assertEquals(AgentCardFetcher.Status.FORBIDDEN, fetcher.fetch(base, Credential.none()).status());
    }
}
