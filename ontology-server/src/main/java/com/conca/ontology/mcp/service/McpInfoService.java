package com.conca.ontology.mcp.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.conca.ontology.agent.service.ModelAgentRegistry;
import com.conca.ontology.mcp.dto.McpInfoDTO;
import com.conca.ontology.mcp.dto.McpOptionDTO;
import com.conca.ontology.mcp.dto.McpSaveDTO;
import com.conca.ontology.mcp.dto.McpTestResultDTO;
import com.conca.ontology.mcp.entity.McpInfoEntity;
import com.conca.ontology.mcp.mapper.McpInfoMapper;
import com.conca.ontology.shared.web.ApiException;

/**
 * MCP 端点注册表编排：CRUD/启停/探测 → 变更后驱逐模型级智能体实例。
 * 「MCP 管理」Tab 与主智能体装配（HarnessAgentFactory）共用本服务：
 * - 装配只读 enabled 行（listEnabled），单个端点注册失败降级告警不阻断装配；
 * - 探测刷新 tools_cache / last_status / last_probe_at（仅诊断展示，不参与装配决策）；
 * - 增删改/启停后 evictAll：模型级实例下次对话惰性重建；
 *   主智能体启动期单例需重启生效（UI 已提示）。
 * 自建智能体（agent_definition.mcps）为保存时快照语义，不受注册表变更影响，零改动。
 *
 * @author tianbaoxing
 * @date 2026-12-21
 */
@Service
public class McpInfoService {

    private static final Logger log = LoggerFactory.getLogger(McpInfoService.class);

    private static final Pattern HTTP_URL = Pattern.compile("^https?://.+$");
    /** 注册表上限：对齐主智能体装配的 MCP 端点数上限（agent 定义 MAX_MCPS 同源） */
    private static final int MAX_SERVERS = 10;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration INIT_TIMEOUT = Duration.ofSeconds(20);

    private final McpInfoMapper mapper;
    private final ModelAgentRegistry modelAgentRegistry;
    private final SecureRandom random = new SecureRandom();

    public McpInfoService(McpInfoMapper mapper, ModelAgentRegistry modelAgentRegistry) {
        this.mapper = mapper;
        this.modelAgentRegistry = modelAgentRegistry;
    }

    // ---------------- 查询 ----------------

    /** 管理列表（更新时间倒序，含探测诊断位） */
    public List<McpInfoDTO> list() {
        return mapper.selectList(
                new LambdaQueryWrapper<McpInfoEntity>().orderByDesc(McpInfoEntity::getUpdatedAt))
                .stream().map(McpInfoDTO::of).toList();
    }

    /** 主智能体装配用：全部启用行（读取顺序即注册顺序，按更新时间倒序） */
    public List<McpInfoEntity> listEnabled() {
        return mapper.selectList(new LambdaQueryWrapper<McpInfoEntity>()
                .eq(McpInfoEntity::getEnabled, true)
                .orderByDesc(McpInfoEntity::getUpdatedAt));
    }

    /** 向导「从注册表选择」下拉：仅启用行（name/url/transport/description 快照） */
    public List<McpOptionDTO> listEnabledForWizard() {
        return listEnabled().stream().map(McpOptionDTO::of).toList();
    }

    // ---------------- CRUD ----------------

    /** 创建（id 服务端生成；名称唯一） */
    public McpInfoDTO create(McpSaveDTO req, String owner) {
        if (mapper.selectCount(null) >= MAX_SERVERS) {
            throw new ApiException(400, "MCP 端点最多 " + MAX_SERVERS + " 个");
        }
        validate(req);
        requireNameFree(req.name().strip(), null);
        String id = "mcp-" + randomHex(8);
        while (mapper.selectById(id) != null) {
            id = "mcp-" + randomHex(8);
        }
        McpInfoEntity e = new McpInfoEntity();
        e.setMcpId(id);
        apply(e, req);
        e.setLastStatus("unprobed");
        e.setOwner(owner);
        String now = now();
        e.setCreatedAt(now);
        e.setUpdatedAt(now);
        mapper.insert(e);
        evictAfterChange("创建");
        return McpInfoDTO.of(e);
    }

    /** 编辑（名称唯一排除自身；version 语义不适用本表，updated_at 刷新） */
    public McpInfoDTO update(String id, McpSaveDTO req) {
        McpInfoEntity e = require(id);
        validate(req);
        requireNameFree(req.name().strip(), id);
        apply(e, req);
        e.setUpdatedAt(now());
        mapper.updateById(e);
        evictAfterChange("编辑");
        return McpInfoDTO.of(e);
    }

    /** 删除 */
    public void delete(String id) {
        require(id);
        mapper.deleteById(id);
        evictAfterChange("删除");
    }

    /** 启停切换（停用后装配跳过该端点） */
    public McpInfoDTO toggle(String id) {
        McpInfoEntity e = require(id);
        e.setEnabled(!Boolean.TRUE.equals(e.getEnabled()));
        e.setUpdatedAt(now());
        mapper.updateById(e);
        evictAfterChange(e.getEnabled() ? "启用" : "停用");
        return McpInfoDTO.of(e);
    }

    // ---------------- 探测 ----------------

    /** 表单「测试连接」：按 url + transport 探测，不落库 */
    public McpTestResultDTO test(String url, String transport) {
        String u = normalizeUrl(url);
        String t = normalizeTransport(transport);
        try {
            McpEndpointConnector.ProbeResult r = McpEndpointConnector.probe(u, t,
                    CONNECT_TIMEOUT, INIT_TIMEOUT);
            return McpTestResultDTO.success(r.transport(), r.tools());
        } catch (Exception e) {
            return McpTestResultDTO.fail("[连接失败] " + e.getMessage());
        }
    }

    /** 列表「探测」：探测已存端点并刷新 tools_cache / last_status / last_probe_at（成功附带实际生效传输方式） */
    public McpInfoDTO probe(String id) {
        McpInfoEntity e = require(id);
        try {
            McpEndpointConnector.ProbeResult r = McpEndpointConnector.probe(e.getUrl(),
                    e.getTransport(), CONNECT_TIMEOUT, INIT_TIMEOUT);
            e.setToolsCache(r.tools());
            e.setLastStatus("ok");
            e.setLastProbeAt(now());
            mapper.updateById(e);
            return McpInfoDTO.probed(e, r.transport());
        } catch (Exception ex) {
            e.setLastStatus("fail");
            e.setLastProbeAt(now());
            mapper.updateById(e);
            return McpInfoDTO.of(e);
        }
    }

    // ---------------- 内部 ----------------

    private McpInfoEntity require(String id) {
        McpInfoEntity e = mapper.selectById(id);
        if (e == null) {
            throw new ApiException(404, "MCP 端点不存在：" + id);
        }
        return e;
    }

    private void validate(McpSaveDTO req) {
        String name = req.name() == null ? "" : req.name().strip();
        if (name.isEmpty() || name.length() > 30) {
            throw new ApiException(400, "名称必填（1-30 字符）");
        }
        if (req.description() != null && req.description().length() > 200) {
            throw new ApiException(400, "描述长度超过上限 200");
        }
        normalizeUrl(req.url());
        normalizeTransport(req.transport());
    }

    private static String normalizeUrl(String url) {
        if (url == null || !HTTP_URL.matcher(url.strip()).matches()) {
            throw new ApiException(400, "MCP URL 必须以 http:// 或 https:// 开头（完整端点地址，如 http://host:8765/mcp）");
        }
        return url.strip();
    }

    private static String normalizeTransport(String transport) {
        if (transport == null || transport.isBlank()) {
            return "";
        }
        return switch (transport.strip().toLowerCase()) {
            case "", "streamable" -> "streamable";
            case "sse" -> "sse";
            default -> throw new ApiException(400, "传输方式仅支持：自动（空）/ streamable / sse");
        };
    }

    private void requireNameFree(String name, String excludeId) {
        McpInfoEntity exists = mapper.selectOne(
                new LambdaQueryWrapper<McpInfoEntity>().eq(McpInfoEntity::getName, name));
        if (exists != null && !exists.getMcpId().equals(excludeId)) {
            throw new ApiException(409, "名称已存在：" + name);
        }
    }

    private static void apply(McpInfoEntity e, McpSaveDTO req) {
        e.setName(req.name().strip());
        e.setDescription(req.description() == null ? "" : req.description().strip());
        e.setUrl(normalizeUrl(req.url()));
        e.setTransport(normalizeTransport(req.transport()));
        e.setEnabled(!Boolean.FALSE.equals(req.enabled()));
    }

    /** 注册表变更后驱逐模型级实例（主智能体单例重启生效，UI 提示） */
    private void evictAfterChange(String action) {
        modelAgentRegistry.evictAll();
        log.info("MCP 注册表已{}，模型级智能体实例已全量驱逐（下次对话按新注册表装配）", action);
    }

    private static String now() {
        return java.time.OffsetDateTime.now().toString();
    }

    private String randomHex(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append("0123456789abcdef".charAt(random.nextInt(16)));
        }
        return sb.toString();
    }
}
