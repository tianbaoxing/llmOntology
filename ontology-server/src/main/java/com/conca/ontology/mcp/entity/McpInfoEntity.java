package com.conca.ontology.mcp.entity;

import java.util.List;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;

/**
 * MCP 端点注册表行（mcp_info，P11）。
 * tools_cache 为可空 JSON（探测成功刷新）；headers 列 DDL 预留鉴权扩展，本期不映射不启用。
 * created_at/updated_at 存 ISO-8601 原文保纳秒精度（对齐 agent_definition 惯例）。
 *
 * @author tianbaoxing
 * @date 2026-12-21
 */
@TableName(value = "mcp_info", autoResultMap = true)
public class McpInfoEntity {

    /** 端点 ID（mcp-<8位hex>） */
    @TableId(value = "mcp_id", type = IdType.INPUT)
    private String mcpId;

    /** 名称（唯一，作 MCP 客户端名） */
    private String name;

    /** 一句话描述 */
    private String description;

    /** 端点地址（http/https 完整地址） */
    private String url;

    /** 传输方式：空=自动 / streamable / sse */
    private String transport;

    /** 是否启用（false=停用，装配跳过） */
    private Boolean enabled;

    /** 最近一次探测到的远端工具清单（展示用缓存，未探测为 null） */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> toolsCache;

    /** 最近探测状态：unprobed / ok / fail */
    private String lastStatus;

    /** 最近探测时间 ISO-8601 原文（未探测为 null） */
    private String lastProbeAt;

    /** 创建者用户名 */
    private String owner;

    /** 创建时间 ISO-8601 原文（保纳秒） */
    private String createdAt;

    /** 更新时间 ISO-8601 原文（保纳秒，列表按此倒序） */
    private String updatedAt;

    public String getMcpId() {
        return mcpId;
    }

    public void setMcpId(String mcpId) {
        this.mcpId = mcpId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getTransport() {
        return transport;
    }

    public void setTransport(String transport) {
        this.transport = transport;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getToolsCache() {
        return toolsCache;
    }

    public void setToolsCache(List<String> toolsCache) {
        this.toolsCache = toolsCache;
    }

    public String getLastStatus() {
        return lastStatus;
    }

    public void setLastStatus(String lastStatus) {
        this.lastStatus = lastStatus;
    }

    public String getLastProbeAt() {
        return lastProbeAt;
    }

    public void setLastProbeAt(String lastProbeAt) {
        this.lastProbeAt = lastProbeAt;
    }

    public String getOwner() {
        return owner;
    }

    public void setOwner(String owner) {
        this.owner = owner;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }

    public String getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(String updatedAt) {
        this.updatedAt = updatedAt;
    }
}
