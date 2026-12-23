package com.conca.ontology.mcp.dto;

import java.util.List;

import com.conca.ontology.mcp.entity.McpInfoEntity;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * MCP 端点行视图（管理列表 / 新建 / 编辑 / 启停 / 探测共用）。
 * 字段名与类型即前端（agents.html「MCP 管理」Tab）读取契约，不可随意调整。
 * probeTransport 仅探测成功时有值（普通响应经 NON_NULL 不输出该字段）。
 *
 * @author tianbaoxing
 * @date 2026-12-23
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpInfoDTO(
        String id,
        String name,
        String description,
        String url,
        String transport,
        boolean enabled,
        List<String> toolsCache,
        int toolCount,
        String lastStatus,
        String lastProbeAt,
        String owner,
        String updatedAt,
        String probeTransport) {

    /** 普通行视图（无探测传输方式） */
    public static McpInfoDTO of(McpInfoEntity e) {
        return probed(e, null);
    }

    /** 探测后视图（成功时带实际生效的传输方式） */
    public static McpInfoDTO probed(McpInfoEntity e, String probeTransport) {
        List<String> tools = e.getToolsCache();
        return new McpInfoDTO(
                e.getMcpId(),
                e.getName(),
                e.getDescription(),
                e.getUrl(),
                e.getTransport(),
                Boolean.TRUE.equals(e.getEnabled()),
                tools,
                tools == null ? 0 : tools.size(),
                e.getLastStatus(),
                e.getLastProbeAt(),
                e.getOwner(),
                e.getUpdatedAt(),
                probeTransport);
    }
}
