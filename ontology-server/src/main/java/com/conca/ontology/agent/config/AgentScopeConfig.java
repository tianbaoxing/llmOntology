package com.conca.ontology.agent.config;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.agentscope.core.studio.StudioManager;
import io.agentscope.harness.agent.HarnessAgent;

/**
 * AgentScope 2.0 Harness 装配入口。
 *
 * 装配逻辑（OpenAI 兼容协议模型 + 工具集 + 中间件 + 状态存储）统一在
 * {@link HarnessAgentFactory}，本类只负责两件事：
 * - llmBaseUrl：内置 HTTP 工具回连本服务的 base-url（主智能体与自建智能体注册表共用）；
 * - harnessAgent：启动期主智能体单例（modelName = app.agent.model；key 未配置注册为
 *   NullBean，问答接口返回明确错误）。Studio 对接须在主智能体装配前执行：
 *   SDK 在 Agent 构造时快照 systemHooks，晚注册的 StudioMessageHook 不生效。
 *
 * @author tianbaoxing
 * @date 2026-08-20
 */
@Configuration
public class AgentScopeConfig {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeConfig.class);

    /** Studio 端口探测超时（毫秒），避免 Studio 未启动时拖慢主服务启动。 */
    private static final int STUDIO_PROBE_TIMEOUT_MS = 800;

    /**
     * 平台内置 HTTP 工具（graph-query 管道等）回连本服务的 base-url。
     * 解析优先级：app.agent.ontology-base-url → 环境变量 ONTOLOGY_BASE_URL → 本机回环端口。
     * 主智能体与自建智能体注册表（AgentRegistry）共用，避免两处各算一份。
     */
    @Bean("llmBaseUrl")
    public String llmBaseUrl(
            @Value("${app.agent.ontology-base-url:${ONTOLOGY_BASE_URL:}}") String ontologyBaseUrl,
            @Value("${server.port:9876}") int serverPort) {
        return (ontologyBaseUrl == null || ontologyBaseUrl.isBlank())
                ? "http://127.0.0.1:" + serverPort
                : ontologyBaseUrl.trim().replaceAll("/+$", "");
    }

    @Bean(destroyMethod = "close")
    public HarnessAgent harnessAgent(
            @Value("${app.agent.api-key:}") String apiKey,
            @Value("${app.agent.model}") String model,
            @Value("${app.agent.studio-url:}") String studioUrl,
            @Value("${app.title:图谱}") String title,
            HarnessAgentFactory factory) throws Exception {

        // key 未配置时返回 null（注册为 NullBean），问答接口返回明确错误，不影响其余功能
        if (!factory.apiKeyPresent()) {
            return null;
        }

        // AgentScope Studio 可视化对接（可选）：初始化成功后自动注册 Run、
        // 全局挂 StudioMessageHook 推送消息、全局注册 OTLP Tracer 上报 Trace。
        // 必须在 HarnessAgent 装配前执行：SDK 在 Agent 构造时快照 systemHooks，
        // 晚于此时机注册的 StudioMessageHook 不会挂到 agent 上（message_table 将无数据）。
        // 装配前先探测 Studio 端口：不可达直接跳过，避免 SDK 内部 3 次重试并抛出
        // RetryExhaustedException 异常栈污染启动日志。
        if (studioUrl != null && !studioUrl.isBlank()) {
            String normalizedUrl = studioUrl.trim().replaceAll("/+$", "");
            if (!studioReachable(normalizedUrl)) {
                log.warn("AgentScope Studio 不可达（{}），跳过 Studio 对接，本次运行不推送可视化数据", normalizedUrl);
            } else {
                try {
                    StudioManager.init()
                            .studioUrl(normalizedUrl)
                            .project(title)
                            .initialize()
                            .block();
                    log.info("AgentScope Studio 对接成功：{}（project={}）", normalizedUrl, title);
                    Runtime.getRuntime().addShutdownHook(new Thread(StudioManager::shutdown));
                } catch (Exception e) {
                    log.warn("AgentScope Studio 连接失败（{}），本次运行不推送可视化数据：{}", normalizedUrl, e.getMessage());
                }
            }
        }

        HarnessAgent agent = factory.build(model);
        return agent;
    }

    /**
     * 探测 Studio 服务端口是否可建立 TCP 连接（逐个别名地址尝试，兼容 localhost 解析出 IPv6 的场景）。
     *
     * @param url Studio 地址，如 http://localhost:3000
     * @return 任一地址可连接返回 true
     */
    private static boolean studioReachable(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host == null) {
                return false;
            }
            int port = uri.getPort() > 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
            for (InetAddress address : InetAddress.getAllByName(host)) {
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(address, port), STUDIO_PROBE_TIMEOUT_MS);
                    return true;
                } catch (Exception ignored) {
                    // 该地址不通，继续尝试下一个
                }
            }
        } catch (Exception e) {
            log.debug("Studio 地址解析失败：{}", url, e);
        }
        return false;
    }
}
