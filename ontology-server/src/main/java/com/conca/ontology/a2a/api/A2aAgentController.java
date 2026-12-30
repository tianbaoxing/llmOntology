package com.conca.ontology.a2a.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.conca.ontology.a2a.dto.A2aAgentCardDTO;
import com.conca.ontology.a2a.dto.A2aConnectivityDTO;
import com.conca.ontology.a2a.dto.A2aDirectoryDTO;
import com.conca.ontology.a2a.service.A2aAgentService;
import com.conca.ontology.shared.web.ApiException;
import com.conca.ontology.shared.web.ApiResponse;
import com.conca.ontology.user.web.SessionUser;

import jakarta.servlet.http.HttpSession;

/**
 * A2A 远端智能体入口（/api/a2a/agents，仅 ADMIN）：发现、展示与连通测试，不发起对话调用。
 * GET  /api/a2a/agents                      → 名单与加载状态（来源、上次加载时间、失败原因、凭证状态）
 * POST /api/a2a/agents/refresh             → 重新加载名单（对任何来源生效）
 * GET  /api/a2a/agents/{name}/card          → 卡片详情（按名单里的地址实时取卡，按需携带凭证）
 * GET  /api/a2a/agents/{name}/connectivity  → 连通测试（取卡一次并归类：正常 / 凭证缺失 / 鉴权失败 / 不可达…）
 */
@RestController
@RequestMapping("/api/a2a/agents")
public class A2aAgentController {

    private final A2aAgentService service;

    public A2aAgentController(A2aAgentService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<A2aDirectoryDTO> list(HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.directory());
    }

    @PostMapping("/refresh")
    public ApiResponse<A2aDirectoryDTO> refresh(HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.refresh());
    }

    @GetMapping("/{name}/card")
    public ApiResponse<A2aAgentCardDTO> card(@PathVariable String name, HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.card(name, SessionUser.of(session).userId()));
    }

    @GetMapping("/{name}/connectivity")
    public ApiResponse<A2aConnectivityDTO> connectivity(@PathVariable String name, HttpSession session) {
        requireAdmin(session);
        return ApiResponse.ok(service.connectivity(name, SessionUser.of(session).userId()));
    }

    /** 拦截器已保证登录；此处兜底防御性校验（与 AgentBuilderController 同惯例） */
    private static void requireAdmin(HttpSession session) {
        SessionUser u = SessionUser.of(session);
        if (u == null) {
            throw new ApiException(401, "未登录或会话已过期");
        }
        if (!u.isAdmin()) {
            throw new ApiException(403, "仅管理员可查看 A2A 远端智能体");
        }
    }
}
