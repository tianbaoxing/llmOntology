package com.conca.ontology.a2a.discovery;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.ai.AiFactory;
import com.alibaba.nacos.api.ai.AiService;
import com.alibaba.nacos.api.ai.model.a2a.AgentCardDetailInfo;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingFactory;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.api.naming.pojo.ListView;

import jakarta.annotation.PreDestroy;

/**
 * Nacos 客户端：唯一持有 {@link AiService}（AI Registry）与 {@link NamingService}（命名服务）的地方。
 * 连接在第一次使用时才建立，Nacos 未启动不影响应用启动；每个方法都受 app.a2a.discovery.timeout-ms 约束。
 */
@Component
public class NacosAiClient {

    private static final Logger log = LoggerFactory.getLogger(NacosAiClient.class);
    private static final int SERVICE_PAGE_SIZE = 200;

    private final DiscoveryProperties properties;

    /**
     * 调用 Nacos 的专用线程池。必须显式设置上下文类加载器：公共 ForkJoinPool 的线程 TCCL 是系统
     * 类加载器，看不到 Spring Boot fat jar 里 BOOT-INF/lib 下的 Nacos 客户端，SPI 会加载为空
     * （表现为 "No server list provider found, SPI load size: 0"）。
     */
    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "nacos-client-call");
        thread.setDaemon(true);
        thread.setContextClassLoader(NacosAiClient.class.getClassLoader());
        return thread;
    });

    private AiService aiService;
    private NamingService namingService;

    public NacosAiClient(DiscoveryProperties properties) {
        this.properties = properties;
    }

    /** 按 agent 名取注册中心里的卡片（含地址 url）；version 为空即取 latest */
    public AgentCardDetailInfo getAgentCard(String agentName) throws NacosException {
        AgentCardDetailInfo card = aiService().getAgentCard(agentName);
        if (card == null) {
            log.warn("[Nacos AI Registry] 查询智能体卡片：agentName={} → 无数据", agentName);
        } else {
            log.info("[Nacos AI Registry] 查询智能体卡片：agentName={} → name={}，url={}，preferredTransport={}，"
                            + "description={}", agentName, card.getName(), card.getUrl(), card.getPreferredTransport(),
                    card.getDescription());
        }
        return card;
    }

    /** 列出分组内的全部服务名（端点以命名服务 &lt;agent 名&gt;::&lt;版本&gt; 存放） */
    public List<String> listServices(String group) throws NacosException {
        List<String> services = new ArrayList<>();
        for (int pageNo = 1; ; pageNo++) {
            ListView<String> page = namingService().getServicesOfServer(pageNo, SERVICE_PAGE_SIZE, group);
            List<String> data = page == null || page.getData() == null ? List.of() : page.getData();
            services.addAll(data);
            if (data.size() < SERVICE_PAGE_SIZE) {
                log.info("[Nacos 命名服务] 分组 [{}] 服务列表（{} 个）：{}", group, services.size(), services);
                return services;
            }
        }
    }

    /** 指定服务的健康实例；为空表示该服务当前没有可用实例 */
    public List<Instance> selectHealthyInstances(String serviceName, String group) throws NacosException {
        List<Instance> instances = namingService().selectInstances(serviceName, group, true);
        log.info("[Nacos 命名服务] 服务 [{}]（分组 [{}]）健康实例 {} 个",
                serviceName, group, instances == null ? 0 : instances.size());
        return instances;
    }

    // ---------------- 连接管理 ----------------

    private Properties connectionProperties() {
        DiscoveryProperties.Nacos nacos = properties.nacos();
        if (nacos == null || nacos.serverAddr() == null || nacos.serverAddr().isBlank()) {
            throw new IllegalStateException("未配置 app.a2a.discovery.nacos.server-addr");
        }
        Properties props = new Properties();
        props.setProperty(PropertyKeyConst.SERVER_ADDR, nacos.serverAddr().trim());
        setIfPresent(props, PropertyKeyConst.NAMESPACE, nacos.namespace());
        setIfPresent(props, PropertyKeyConst.USERNAME, nacos.username());
        setIfPresent(props, PropertyKeyConst.PASSWORD, nacos.password());
        setIfPresent(props, PropertyKeyConst.ACCESS_KEY, nacos.accessKey());
        setIfPresent(props, PropertyKeyConst.SECRET_KEY, nacos.secretKey());
        return props;
    }

    private synchronized AiService aiService() throws NacosException {
        if (aiService == null) {
            aiService = bounded(() -> AiFactory.createAiService(connectionProperties()));
        }
        return aiService;
    }

    private synchronized NamingService namingService() throws NacosException {
        if (namingService == null) {
            namingService = bounded(() -> NamingFactory.createNamingService(connectionProperties()));
        }
        return namingService;
    }

    /**
     * Nacos 调用是阻塞式的，放到专用线程池执行（线程 TCCL 已设为应用类加载器）；超时即放弃，
     * 调用方按「本次注册中心不可用」处理。
     */
    private <T> T bounded(java.util.concurrent.Callable<T> call) throws NacosException {
        long timeoutMs = properties.timeoutMsOrDefault();
        CompletableFuture<T> future = CompletableFuture.supplyAsync(() -> {
            try {
                return call.call();
            } catch (NacosException | IllegalStateException e) {
                throw new CompletionException(e);
            } catch (Exception e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        }, executor);
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new NacosException(NacosException.SERVER_ERROR, "调用 Nacos 超时（" + timeoutMs + "ms）");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NacosException(NacosException.SERVER_ERROR, "调用 Nacos 被中断", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof NacosException nacos) {
                throw nacos;
            }
            if (cause instanceof IllegalStateException illegal) {
                throw illegal;
            }
            throw new IllegalStateException(cause.getMessage(), cause);
        }
    }

    private static void setIfPresent(Properties props, String key, String value) {
        if (value != null && !value.isBlank()) {
            props.setProperty(key, value.trim());
        }
    }

    @PreDestroy
    public void shutdown() {
        if (aiService != null) {
            try {
                aiService.shutdown();
            } catch (Exception e) {
                log.warn("Nacos AI Registry 客户端关闭失败：{}", e.getMessage());
            }
        }
        if (namingService != null) {
            try {
                namingService.shutDown();
            } catch (Exception e) {
                log.warn("Nacos NamingService 客户端关闭失败：{}", e.getMessage());
            }
        }
        executor.shutdownNow();
    }
}
