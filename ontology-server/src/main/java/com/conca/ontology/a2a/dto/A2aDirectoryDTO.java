package com.conca.ontology.a2a.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.conca.ontology.a2a.auth.CredentialProvider;
import com.conca.ontology.a2a.discovery.AgentDirectory;

/**
 * 远端智能体名单与加载状态。
 *
 * @param provider 当前来源（config / none / nacos / consul / polaris）
 * @param refreshable 是否定时刷新
 * @param cacheSeconds 定时刷新周期（秒）
 * @param lastLoadedAt 最近一次成功加载时间；null = 尚未成功加载过
 * @param lastError 最近一次加载失败的原因；null = 最近一次加载成功
 * @param agents 当前名单（加载失败时为上一次成功加载的名单）
 */
public record A2aDirectoryDTO(String provider, boolean refreshable, long cacheSeconds,
        Instant lastLoadedAt, String lastError, List<A2aAgentDTO> agents) {

    public static A2aDirectoryDTO of(AgentDirectory directory, CredentialProvider credentials,
            Map<String, String> lastConnectivity) {
        List<A2aAgentDTO> agents = directory.agents().stream()
                .map(agent -> A2aAgentDTO.of(agent, credentials, lastConnectivity.get(agent.name()))).toList();
        return new A2aDirectoryDTO(directory.provider(), directory.refreshable(), directory.cacheSeconds(),
                directory.lastLoadedAt(), directory.lastError(), agents);
    }
}
