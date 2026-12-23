package com.conca.ontology.mcp.dto;

/**
 * MCP 端点探测请求（表单「测试连接」按钮，入参 url + transport，不落库）
 *
 * @author tianbaoxing
 * @date 2026-12-21
 */
public record McpTestDTO(String url, String transport) {
}
