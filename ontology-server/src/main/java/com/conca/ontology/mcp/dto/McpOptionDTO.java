package com.conca.ontology.mcp.dto;

import com.conca.ontology.mcp.entity.McpInfoEntity;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 注册表启用行选项（智能体向导 MCP 行「从注册表选择」下拉数据）。
 *
 * @author tianbaoxing
 * @date 2026-12-23
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpOptionDTO(String name, String url, String transport, String description) {

    public static McpOptionDTO of(McpInfoEntity e) {
        return new McpOptionDTO(e.getName(), e.getUrl(), e.getTransport(), e.getDescription());
    }
}
