package com.conca.ontology.mcp.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * MCP 表单「测试连接」结果（不落库）。
 * 成功：ok=true + transport + tools；失败：ok=false + detail（空值字段经 NON_NULL 不输出）。
 *
 * @author tianbaoxing
 * @date 2026-12-23
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpTestResultDTO(boolean ok, String transport, List<String> tools, String detail) {

    /** 连接成功：实际生效的传输方式 + 远端工具清单 */
    public static McpTestResultDTO success(String transport, List<String> tools) {
        return new McpTestResultDTO(true, transport, tools, null);
    }

    /** 连接失败：面向 UI 直接展示的说明 */
    public static McpTestResultDTO fail(String detail) {
        return new McpTestResultDTO(false, null, null, detail);
    }
}
