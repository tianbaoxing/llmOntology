package com.conca.ontology.mcp.service;

import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;

/**
 * MCP 端点连接器：注册表驱动的探测与注册共用核心（ontology-server 本地实现，
 * 不复用 agent-runtime 的 McpSupport——其探测不回传实际生效的传输方式）。
 *
 * 传输方式语义（与注册表 transport 列一致）：
 * - ""（自动）：先 Streamable HTTP（官方主推），失败退回 SSE；
 * - "streamable"：仅 Streamable HTTP；
 * - "sse"：仅 SSE。
 *
 * URL 语义：存完整端点地址（如 http://host:8765/mcp 或 http://host:8765/sse）。
 * SDK 约定 sseTransport(url) 的拆分规则为「URL 路径即 SSE 端点」，
 * 故 SSE 候选地址按服务端惯例推导：已是 /sse 结尾原样使用；否则剥 /mcp 后缀拼 /sse。
 *
 * @author tianbaoxing
 * @date 2026-12-21
 */
public final class McpEndpointConnector {

    private static final Logger log = LoggerFactory.getLogger(McpEndpointConnector.class);

    public static final String TRANSPORT_STREAMABLE = "streamable";
    public static final String TRANSPORT_SSE = "sse";

    private McpEndpointConnector() {
    }

    /** 探测结果：实际生效的传输方式 + 远端工具清单 */
    public record ProbeResult(String transport, List<String> tools) {
    }

    /** 注册结果：实际生效的传输方式 + 客户端句柄（探测链路用完即关；装配链路随智能体生命周期持有） */
    public record Registration(String transport, McpClientWrapper wrapper) {
    }

    /**
     * 探测：临时 Toolkit 注册 → 读工具清单 → 立即关闭连接。
     * 全部候选传输失败抛 IllegalStateException（消息面向 UI 直接展示）。
     */
    public static ProbeResult probe(String url, String transport, Duration connectTimeout,
            Duration initTimeout) {
        Toolkit toolkit = new Toolkit();
        Registration reg = register(toolkit, "probe", url, transport, connectTimeout, initTimeout);
        if (reg == null) {
            throw new IllegalStateException("MCP 端点握手失败（Streamable 与 SSE 均未连通）：" + url);
        }
        try {
            return new ProbeResult(reg.transport(), toolkit.getToolNames().stream().sorted().toList());
        } finally {
            closeQuietly(reg.wrapper());
        }
    }

    /**
     * 注册到目标 Toolkit（智能体装配链路）：成功打日志并挂进程关闭钩子，
     * 单个传输失败降级告警，全部失败返回 null（不阻断调用方装配）。
     *
     * @return 注册结果；全部候选传输失败返回 null
     */
    public static Registration register(Toolkit toolkit, String name, String url, String transport,
            Duration connectTimeout, Duration initTimeout) {
        if (TRANSPORT_SSE.equalsIgnoreCase(transport)) {
            return tryRegister(toolkit, name, sseUrl(url), false, connectTimeout, initTimeout);
        }
        // 自动 / 指定 streamable：先试 Streamable HTTP
        Registration reg = tryRegister(toolkit, name, url, true, connectTimeout, initTimeout);
        if (reg != null || TRANSPORT_STREAMABLE.equalsIgnoreCase(transport)) {
            return reg;
        }
        // 自动模式 SSE 兜底
        return tryRegister(toolkit, name, sseUrl(url), false, connectTimeout, initTimeout);
    }

    /**
     * 单次尝试：构建客户端 → initialize 握手注册。成功挂进程关闭钩子，
     * 失败关连接返回 null。
     */
    private static Registration tryRegister(Toolkit toolkit, String name, String url,
            boolean streamable, Duration connectTimeout, Duration initTimeout) {
        McpClientWrapper wrapper = null;
        try {
            McpClientBuilder builder = McpClientBuilder.create(name).timeout(connectTimeout);
            if (streamable) {
                builder.streamableHttpTransport(url);
            } else {
                builder.sseTransport(url);
            }
            wrapper = builder.buildSync();
            toolkit.registerMcpClient(wrapper).block(initTimeout);
            String transport = streamable ? TRANSPORT_STREAMABLE : TRANSPORT_SSE;
            log.info("MCP 客户端 [{}] 已注册（transport={}，url={}）", name, transport, url);
            // wrapper 上文有重新赋值（非 effectively final），lambda 引用需经 final 副本
            final McpClientWrapper client = wrapper;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> closeQuietly(client)));
            return new Registration(transport, wrapper);
        } catch (Exception e) {
            log.warn("MCP 客户端 [{}] 注册失败（transport={}，url={}）：{}", name,
                    streamable ? TRANSPORT_STREAMABLE : TRANSPORT_SSE, url, e.getMessage());
            closeQuietly(wrapper);
            return null;
        }
    }

    /** SSE 候选地址：已是 /sse 结尾原样使用；否则剥 /mcp 后缀拼 /sse（MCP 服务端惯例） */
    private static String sseUrl(String url) {
        if (url.matches("(?i).*/sse/?$")) {
            return url;
        }
        return url.replaceAll("(?i)/mcp/?$", "") + "/sse";
    }

    private static void closeQuietly(McpClientWrapper wrapper) {
        if (wrapper != null) {
            try {
                wrapper.close();
            } catch (Exception ignore) {
                // 忽略关闭异常
            }
        }
    }
}
