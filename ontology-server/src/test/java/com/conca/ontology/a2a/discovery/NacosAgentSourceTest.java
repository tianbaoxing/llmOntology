package com.conca.ontology.a2a.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.alibaba.nacos.api.ai.model.a2a.AgentCardDetailInfo;
import com.alibaba.nacos.api.ai.model.a2a.SecurityScheme;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.conca.ontology.a2a.auth.AgentCardFetcher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/**
 * Nacos 来源：注册中心卡片无安全声明时，以远端实时卡片判断鉴权要求。
 */
class NacosAgentSourceTest {

    static final String LIVE_CARD = """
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

    static final String LIVE_CARD_NO_AUTH = """
            {
              "name": "loan-agent", "description": "贷款智能体", "url": "http://127.0.0.1:0/",
              "version": "1.0.0", "protocolVersion": "0.3.0",
              "capabilities": {"streaming": false, "pushNotifications": false, "stateTransitionHistory": false},
              "defaultInputModes": ["text/plain"], "defaultOutputModes": ["text/plain"],
              "skills": []
            }
            """;

    HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    String startServer(String card) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(AgentCardFetcher.CARD_PATH, exchange -> {
            byte[] body = card.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    NacosAgentSource source(String baseUrl, SecurityScheme scheme) {
        DiscoveryProperties properties = new DiscoveryProperties(null, null, 2000, null, null, null);
        NacosAiClient client = new NacosAiClient(properties) {
            @Override
            public List<String> listServices(String group) {
                return List.of("loan-agent::1.0.0");
            }

            @Override
            public List<Instance> selectHealthyInstances(String serviceName, String group) {
                return List.of(new Instance());
            }

            @Override
            public AgentCardDetailInfo getAgentCard(String agentName) {
                AgentCardDetailInfo card = new AgentCardDetailInfo();
                card.setName("loan-agent");
                card.setUrl(baseUrl);
                card.setDescription("贷款智能体");
                if (scheme != null) {
                    card.setSecuritySchemes(java.util.Map.of("bearerAuth", scheme));
                    card.setSecurity(List.of(java.util.Map.of("bearerAuth", List.of())));
                }
                return card;
            }
        };
        return new NacosAgentSource(properties, client, new AgentCardFetcher(properties, new ObjectMapper()));
    }

    @Test
    void registryCardWithoutSecurity_fallsBackToLiveCard() throws Exception {
        String base = startServer(LIVE_CARD);
        RemoteAgent agent = source(base, null).load().get(0);
        assertEquals(AuthRequirement.Kind.BEARER, agent.auth().kind());
        assertEquals("JWT Bearer（bearerAuth）", agent.auth().summary());
    }

    @Test
    void liveCardAlsoHasNoSecurity_staysNone() throws Exception {
        String base = startServer(LIVE_CARD_NO_AUTH);
        assertEquals(AuthRequirement.Kind.NONE, source(base, null).load().get(0).auth().kind());
    }

    @Test
    void liveCardUnreachable_keepsRegistryResult() throws Exception {
        RemoteAgent agent = source("http://127.0.0.1:1", null).load().get(0);
        assertEquals(AuthRequirement.Kind.NONE, agent.auth().kind());
    }

    @Test
    void registryCardWithSecurity_isUsedDirectly() throws Exception {
        String base = startServer(LIVE_CARD_NO_AUTH);
        SecurityScheme scheme = new SecurityScheme();
        scheme.put("type", "http");
        scheme.put("scheme", "bearer");
        RemoteAgent agent = source(base, scheme).load().get(0);
        assertEquals(AuthRequirement.Kind.BEARER, agent.auth().kind());
    }
}
