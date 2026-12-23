package com.conca.ontology.mcp.dto;

/**
 * MCP 端点保存请求（「MCP 管理」Tab 新建/编辑表单）
 *
 * @param transport 传输方式：空=自动（Streamable 优先，SSE 兜底）/ streamable / sse
 * @param enabled 是否启用（null 视为 true）
 *
 * @author tianbaoxing
 * @date 2026-12-21
 */
public record McpSaveDTO(String name, String description, String url, String transport, Boolean enabled) {
}
