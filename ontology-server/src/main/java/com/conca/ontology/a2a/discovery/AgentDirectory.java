package com.conca.ontology.a2a.discovery;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

/**
 * 当前可用的远端 A2A 智能体名单。数据来自 app.a2a.discovery.provider 选中的 {@link AgentSource} 插件：
 * config = 读 application.yml 的 app.a2a.agents；none = 空名单；
 * 注册中心类插件（nacos / consul / polaris）= 注册中心里的智能体，按 cache-seconds 定时刷新。
 *
 * 与独立进程版的差别：来源不可用不阻断平台启动（首次访问/定时刷新时再试），加载失败保留上一次名单并记录原因；
 * 名单仅供页面展示，没有「名单变化通知」消费方。
 */
@Component
public class AgentDirectory {

    private static final Logger log = LoggerFactory.getLogger(AgentDirectory.class);

    private final DiscoveryProperties properties;
    private final Map<String, AgentSource> sources;
    private final AgentSource source;

    private volatile List<RemoteAgent> agents = List.of();
    /** 最近一次成功加载的时间；null = 尚未成功加载过 */
    private volatile Instant lastLoadedAt;
    /** 最近一次加载失败的原因；null = 最近一次加载成功 */
    private volatile String lastError;
    private volatile boolean attempted;
    private ScheduledExecutorService scheduler;

    public AgentDirectory(DiscoveryProperties properties, List<AgentSource> sources) {
        this.properties = properties;
        this.sources = sources.stream().collect(Collectors.toUnmodifiableMap(AgentSource::id, s -> s));
        String provider = properties.providerOrDefault();
        this.source = this.sources.get(provider);
        if (this.source == null) {
            throw new IllegalStateException(
                    "app.a2a.discovery.provider 取值非法：" + provider + "（可选：" + this.sources.keySet() + "）");
        }
    }

    /** 当前来源标识（config / none / nacos / consul / polaris） */
    public String provider() {
        return source.id();
    }

    /** 当前来源是否定时刷新 */
    public boolean refreshable() {
        return source.refreshable();
    }

    /** 定时刷新周期（秒） */
    public long cacheSeconds() {
        return properties.cacheSecondsOrDefault();
    }

    public Instant lastLoadedAt() {
        return lastLoadedAt;
    }

    public String lastError() {
        return lastError;
    }

    /** 当前名单（不可变）；尚未加载过时先加载一次 */
    public List<RemoteAgent> agents() {
        ensureLoaded();
        return agents;
    }

    /** 按智能体名取远端信息；不在名单里返回 null */
    public RemoteAgent find(String name) {
        for (RemoteAgent agent : agents()) {
            if (agent.name().equals(name)) {
                return agent;
            }
        }
        return null;
    }

    /**
     * 重新加载名单（页面「刷新」按钮与定时刷新共用）。
     * 失败不抛出：保留上一次名单并记录原因，页面据此展示错误状态。
     */
    public synchronized void refresh() {
        attempted = true;
        List<RemoteAgent> fresh;
        try {
            fresh = source.load();
        } catch (Exception e) {
            lastError = message(e);
            log.warn("远端智能体名单加载失败（来源={}），保留上一次名单（{} 个）：{}",
                    source.id(), agents.size(), lastError);
            return;
        }
        boolean changed = !fresh.equals(agents);
        agents = fresh;
        lastLoadedAt = Instant.now();
        lastError = null;
        if (changed) {
            log.info("远端智能体名单已更新（来源={}，共 {} 个）：{}", source.id(), agents.size(), names(agents));
        }
    }

    /** 应用就绪后预热一次并开始定时刷新（仅可刷新的来源）；预热失败不影响启动 */
    @EventListener(ApplicationReadyEvent.class)
    void startRefresh() {
        refresh();
        if (!source.refreshable()) {
            return;
        }
        long periodSeconds = cacheSeconds();
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "a2a-directory-refresh");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::refresh, periodSeconds, periodSeconds, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stopRefresh() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    private synchronized void ensureLoaded() {
        if (!attempted) {
            refresh();
        }
    }

    private static List<String> names(List<RemoteAgent> agents) {
        return agents.stream().map(RemoteAgent::name).toList();
    }

    /** 异常链前 5 层的 message 拼接，便于定位注册中心连接/鉴权问题 */
    private static String message(Throwable e) {
        StringBuilder text = new StringBuilder(describe(e));
        Throwable cause = e.getCause();
        for (int depth = 0; cause != null && depth < 5; depth++) {
            text.append(" ← ").append(describe(cause));
            cause = cause.getCause();
        }
        return text.toString();
    }

    private static String describe(Throwable e) {
        return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
    }
}
