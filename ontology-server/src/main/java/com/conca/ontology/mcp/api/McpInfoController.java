package com.conca.ontology.mcp.api;

import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.conca.ontology.mcp.dto.McpInfoDTO;
import com.conca.ontology.mcp.dto.McpOptionDTO;
import com.conca.ontology.mcp.dto.McpSaveDTO;
import com.conca.ontology.mcp.dto.McpTestDTO;
import com.conca.ontology.mcp.dto.McpTestResultDTO;
import com.conca.ontology.mcp.service.McpInfoService;
import com.conca.ontology.shared.web.ApiException;
import com.conca.ontology.shared.web.ApiResponse;
import com.conca.ontology.user.web.SessionUser;

import jakarta.servlet.http.HttpSession;

/**
 * MCP 端点注册表入口（/api/mcp，仅 ADMIN）：
 * GET    /api/mcp               → 管理列表（含探测诊断位）
 * GET    /api/mcp/enabled       → 启用行清单（智能体向导「从注册表选择」下拉）
 * POST   /api/mcp               → 创建（名称唯一，上限 10）
 * PUT    /api/mcp/{id}          → 编辑（变更后驱逐模型级实例重建生效）
 * DELETE /api/mcp/{id}          → 删除
 * POST   /api/mcp/{id}/toggle   → 启停切换
 * POST   /api/mcp/{id}/probe    → 探测已存端点（刷新 tools_cache/last_status）
 * POST   /api/mcp/test          → 表单测试连接（url + transport，不落库）
 *
 * @author tianbaoxing
 * @date 2026-12-21
 */
@RestController
@RequestMapping("/api/mcp")
public class McpInfoController {

    private final McpInfoService service;

    public McpInfoController(McpInfoService service) {
        this.service = service;
    }

    /** 管理列表（更新时间倒序） */
    @GetMapping
    public ApiResponse<List<McpInfoDTO>> list(HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.list());
    }

    /** 启用行清单（智能体向导 MCP 行「从注册表选择」下拉数据） */
    @GetMapping("/enabled")
    public ApiResponse<List<McpOptionDTO>> enabled(HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.listEnabledForWizard());
    }

    /** 创建 */
    @PostMapping
    public ApiResponse<McpInfoDTO> create(@RequestBody McpSaveDTO request,
            HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.create(request, SessionUser.of(session).userId()));
    }

    /** 编辑 */
    @PutMapping("/{id}")
    public ApiResponse<McpInfoDTO> update(@PathVariable String id,
            @RequestBody McpSaveDTO request, HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.update(id, request));
    }

    /** 删除 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable String id, HttpSession session) {
        requireAdmin(session);
        service.delete(id);
        return ApiResponse.ok(null);
    }

    /** 启停切换 */
    @PostMapping("/{id}/toggle")
    public ApiResponse<McpInfoDTO> toggle(@PathVariable String id, HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.toggle(id));
    }

    /** 探测已存端点（刷新诊断位） */
    @PostMapping("/{id}/probe")
    public ApiResponse<McpInfoDTO> probe(@PathVariable String id, HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.probe(id));
    }

    /** 表单测试连接（不落库，返回实际生效传输方式 + 工具清单） */
    @PostMapping("/test")
    public ApiResponse<McpTestResultDTO> test(@RequestBody McpTestDTO request,
            HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.test(request.url(), request.transport()));
    }

    // ---------------- 内部 ----------------

    /** 拦截器已保证登录；此处兜底防御性校验（与 AgentBuilderController 同惯例） */
    private static void requireAdmin(HttpSession session) {
        SessionUser u = SessionUser.of(session);
        if (u == null) {
            throw new ApiException(401, "未登录或会话已过期");
        }
        if (!u.isAdmin()) {
            throw new ApiException(403, "仅管理员可管理 MCP 端点");
        }
    }
}
