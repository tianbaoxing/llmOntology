package com.conca.ontology.agent.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.conca.ontology.a2a.discovery.RemoteAgent;
import com.conca.ontology.a2a.service.A2aSubagentFactory;
import com.conca.ontology.agent.middleware.ContentSecurityMiddleware;
import com.conca.ontology.agent.middleware.PathBoundaryMiddleware;
import com.conca.ontology.agent.middleware.RolePermissionMiddleware;
import com.conca.ontology.agent.service.GeoLocationService;
import com.conca.ontology.agent.service.ToolOriginRegistry;
import com.conca.ontology.agent.tool.ChartPluginTool;
import com.conca.ontology.agent.tool.CurrentTimeTool;
import com.conca.ontology.agent.tool.GetLocationTool;
import com.conca.ontology.agent.tool.HttpRequestOntologyQueryTool;
import com.conca.ontology.agent.tool.SystemResourceTool;
import com.conca.ontology.content.service.ContentSecurityService;
import com.conca.ontology.disjoint.service.DisjointRuleService;
import com.conca.ontology.disjoint.tool.DisjointRulesTool;
import com.conca.ontology.mcp.entity.McpInfoEntity;
import com.conca.ontology.mcp.service.McpEndpointConnector;
import com.conca.ontology.mcp.service.McpInfoService;
import com.conca.ontology.shared.db.AgentDistributedStores;
import com.conca.ontology.shared.db.MySqlAgentStateStores;
import com.conca.ontology.shared.web.ApiException;
import com.conca.ontology.user.service.RolePermissionService;

import io.agentscope.core.tool.Toolkit;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.filesystem.spec.LocalFilesystemSpec;
import io.agentscope.harness.agent.filesystem.spec.RemoteFilesystemSpec;
import io.agentscope.harness.agent.workspace.LocalFsMode;

/**
 * 主智能体装配工厂：把「按 modelName 构建 HarnessAgent」从启动期单例中抽出，
 * 供两类调用方复用——
 * - AgentScopeConfig.harnessAgent：启动期主智能体单例（modelName = app.agent.model）；
 * - ModelAgentRegistry：chat 页模型切换的模型级实例（modelName = 用户所选 slug）。
 *
 * 各模型级实例与主智能体仅 modelName 不同，其余完全一致（同名 ontology-assistant、
 * 同工作区、同状态存储/分布式 KV、同中间件与工具集），切换模型后会话与记忆天然连续。
 *
 * 工具层仅注册 HttpRequestOntologyQueryTool——一个无业务语义的哑 HTTP 管道
 * （path 白名单 /api/llm/），查询协议由 ontology-query skill 承载，保证"查询经由 skills"；
 * harness 内置的 execute 在 Windows 下存在参数死锁（working_directory 单引号拼接），
 * skill 已约束本项目环境禁止调用 execute。
 *
 * @author tianbaoxing
 * @date 2026-10-30
 */
@Component
public class HarnessAgentFactory {

    private static final Logger log = LoggerFactory.getLogger(HarnessAgentFactory.class);

    private final String title;
    private final String baseUrl;
    private final String apiKey;
    private final String workspaceDir;
    private final String dataRootCfg;
    private final String skillsDir;
    private final boolean distributedStoreEnabled;
    private final String llmBaseUrl;
    private final javax.sql.DataSource dataSource;
    private final DisjointRuleService disjointRuleService;
    private final GeoLocationService geoLocationService;
    private final ContentSecurityService contentSecurityService;
    private final RolePermissionService rolePermissionService;
    private final ToolOriginRegistry toolOriginRegistry;
    private final A2aSubagentFactory a2aSubagents;
    /**
     * McpInfoService 经 ObjectProvider 延迟解析：其构造链已注入 ModelAgentRegistry →
     * 本工厂，直接构造注入会形成循环依赖（Spring Boot 2.6+ 默认禁止）；
     * 装配发生在 build() 调用期（启动期单例/首次对话），届时容器早已就绪。
     */
    private final ObjectProvider<McpInfoService> mcpInfoServiceProvider;

    public HarnessAgentFactory(
            @Value("${app.title:图谱}") String title,
            @Value("${app.agent.base-url}") String baseUrl,
            @Value("${app.agent.api-key:}") String apiKey,
            @Value("${app.agent.workspace-dir}") String workspaceDir,
            @Value("${app.agent.data-root:data}") String dataRootCfg,
            @Value("${app.agent.skills-dir:}") String skillsDir,
            @Value("${app.agent.distributed-store.enabled:false}") boolean distributedStoreEnabled,
            ObjectProvider<McpInfoService> mcpInfoServiceProvider,
            @Qualifier("llmBaseUrl") String llmBaseUrl,
            javax.sql.DataSource dataSource,
            DisjointRuleService disjointRuleService,
            GeoLocationService geoLocationService,
            ContentSecurityService contentSecurityService,
            RolePermissionService rolePermissionService,
            ToolOriginRegistry toolOriginRegistry,
            A2aSubagentFactory a2aSubagents) {
        this.title = title;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.workspaceDir = workspaceDir;
        this.dataRootCfg = dataRootCfg;
        this.skillsDir = skillsDir;
        this.distributedStoreEnabled = distributedStoreEnabled;
        this.mcpInfoServiceProvider = mcpInfoServiceProvider;
        this.llmBaseUrl = llmBaseUrl;
        this.dataSource = dataSource;
        this.disjointRuleService = disjointRuleService;
        this.geoLocationService = geoLocationService;
        this.contentSecurityService = contentSecurityService;
        this.rolePermissionService = rolePermissionService;
        this.toolOriginRegistry = toolOriginRegistry;
        this.a2aSubagents = a2aSubagents;
    }

    /** API key 是否已配置（未配置时主智能体单例注册为 NullBean，问答接口返回明确错误） */
    public boolean apiKeyPresent() {
        return apiKey != null && !apiKey.isBlank();
    }

    /**
     * 按 modelName 装配一个与主智能体同等能力的 HarnessAgent。
     * key 未配置抛 503（模型级实例构建期明确失败，不走 NullBean 语义）。
     */
    public HarnessAgent build(String modelName) throws Exception {
        if (!apiKeyPresent()) {
            throw new ApiException(503,
                    "未配置 OPENROUTER_API_KEY：请在项目根目录 .env 中填写后重启服务（模板见 .env.example）。");
        }

        OpenAIChatModel chatModel = OpenAIChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .stream(true)
                .build();

        Files.createDirectories(Path.of(workspaceDir));
        // 框架固定约定：工作区技能目录 = <workspace>/skills（SKILLS_DIR 常量，目录名不可改）；
        // 加载前有 isDirectory 检查，必须预先创建才会被识别（多实例共享目录，幂等）
        Files.createDirectories(Path.of(workspaceDir, "skills"));

        // 防线二：文件边界中间件（构造时校验数据根存在、工作区在其内，fail-fast）
        PathBoundaryMiddleware boundary = new PathBoundaryMiddleware(dataRootCfg, Path.of(workspaceDir));

        // 可选：额外挂载自定义全局技能目录（projectGlobalSkillsDir，与工作区 skills 并存）
        Path globalSkillsDir = null;
        if (skillsDir != null && !skillsDir.isBlank()) {
            globalSkillsDir = Path.of(skillsDir);
            Files.createDirectories(globalSkillsDir);
        }

        // 系统提示词中的图谱名来自 app.title 配置，避免硬编码
        String sysPrompt = "你是「" + title + "」的智能问答助手。"
                + "请用中文回答用户问题，回答需简洁、准确、有条理。"
                + "当问题涉及事实信息而不确定时，如实说明，不要编造。";

        Toolkit toolkit = new Toolkit();
        // 哑 HTTP 管道：base-url 服务端固定（llmBaseUrl Bean 统一解析），agent 只传 path（前缀白名单 /api/llm/）
        toolkit.registerTool(new HttpRequestOntologyQueryTool(llmBaseUrl));
        // 互斥约束词典工具：agent 侧幻觉抑制。有 tool 就优先调工具；工具不可用时走
        // /api/llm/disjoint-rules HTTP 通道兜底。
        toolkit.registerTool(new DisjointRulesTool(disjointRuleService));
        toolkit.registerTool(new ChartPluginTool());
        // 当前时间工具：时效性问题先取服务端时钟，抑制凭训练记忆猜日期
        toolkit.registerTool(new CurrentTimeTool());
        // 位置工具：本地化问题先取访问者位置（客户端 IP 经 ctx 注入，GeoLite2 本地查询）
        toolkit.registerTool(new GetLocationTool(geoLocationService));
        // 系统资源工具：JVM 堆/内存池/GC/CPU/线程实时快照 + 手动触发 GC
        toolkit.registerTool(new SystemResourceTool());
        log.info("AgentScope Toolkit 已注册（model={}）：{}", modelName, toolkit.getToolNames());
        // 归属快照：此刻 Toolkit 仅含本项目注册的工具（MCP 与 harness 内置工具要到 build() 才合入）
        toolOriginRegistry.recordCustom(toolkit.getToolNames());

        // MCP 外接工具（注册表驱动）：mcp_info 表 enabled 行，Toolkit 原生 registerMcpClient
        // 注册（工具 isMcp=true，追踪/Studio 自动识别 tool_source=mcp）；
        // 注册前先做 TCP 连通性预检：地址不通仅告警一次并跳过，不阻断装配；
        // 自动传输 Streamable 优先→SSE 兜底。
        List<McpInfoEntity> mcpEndpoints = mcpInfoServiceProvider.getObject().listEnabled();
        for (McpInfoEntity mcp : mcpEndpoints) {
            McpEndpointConnector.Registration reg = McpEndpointConnector.register(toolkit,
                    mcp.getName(), mcp.getUrl(), mcp.getTransport(),
                    Duration.ofSeconds(15), Duration.ofSeconds(20));
            if (reg == null) {
                // 不可达已由预检告警、握手失败已由 tryRegister 告警，此处不再重复打印
                log.debug("MCP 端点 [{}] 未注册，本实例不提供该端点工具", mcp.getName());
            }
        }

        List<RemoteAgent> remoteAgents = a2aSubagents.attachable();
        HarnessAgent.Builder builder = HarnessAgent.builder()
                .name("ontology-assistant")
                .description(title + "问答助手")
                .sysPrompt(sysPrompt + delegation(remoteAgents))
                .model(chatModel)
                .workspace(Path.of(workspaceDir));
        if (distributedStoreEnabled) {
            // 工作区共享存储（四链统一架构）：运行时产物（记忆/会话/技能缓存）写入 MySQL KV 表
            // agent_kv_main，多副本共享；本地 workspace 目录降级为只读种子（两层读兜底）。
            // 会话状态收编进 distributedStore（内部仍为 agent_state_main 同款表，存量会话零迁移），
            // 不再显式 .stateStore；USER 级隔离：KV 命名空间按登录用户区分，记忆/会话天然多租户
            builder.distributedStore(AgentDistributedStores.create(dataSource,
                            MySqlAgentStateStores.MAIN, AgentDistributedStores.KV_MAIN))
                    .filesystem(new RemoteFilesystemSpec().isolationScope(IsolationScope.USER));
        } else {
            // 本机模式（现状）：防线一 harness 文件工具允许根收敛为数据根（data/），ROOTED 模式界外拒绝
            builder.filesystem(new LocalFilesystemSpec()
                            .project(boundary.dataRoot())
                            .projectWritable(true)
                            .mode(LocalFsMode.ROOTED))
                    .stateStore(MySqlAgentStateStores.create(dataSource, MySqlAgentStateStores.MAIN));
        }
        builder.maxIters(16)
                .toolkit(toolkit)
                .middleware(new ContentSecurityMiddleware(contentSecurityService))
                // 角色权限拦截（order=2，内置中间件外层）：onActing 硬拦被禁工具/
                // agent_spawn(agent_id)/load_skill_through_path(skillId)，
                // onSystemPrompt 追加权限提示；技能隐藏由 SkillFilter（ctx 注入）承担
                .middleware(new RolePermissionMiddleware(rolePermissionService))
                // 文件边界拦截（order=3，角色权限外层）：界外路径 fail-closed 拒绝
                .middleware(boundary);
                // 最小化开放面：禁用 harness 内置高危/无关能力
                // .disableShellTool()
                // .disableFilesystemTools()
                // .disableSubagents()
                // .disableDynamicSubagents()
                // .disableToolsConfig();
        // 注意：不能调用 disableDynamicSkills()——它会跳过 HarnessSkillMiddleware 装配，
        // 导致技能既不注册 skill 工具也不注入技能清单 prompt，模型完全无法感知技能
        if (globalSkillsDir != null) {
            builder.projectGlobalSkillsDir(globalSkillsDir);
        }

        // A2A 远端智能体：名单里平台可调用的远端以子智能体形态接入（agent_spawn 委派，角色权限按名称管控）。
        // 名单为装配时快照，名单变化后重启生效；取卡与远端调用失败只在委派时作为失败结果返回，不阻断装配
        for (RemoteAgent remote : remoteAgents) {
            builder.subagentFactory(remote.name(), describe(remote), id -> a2aSubagents.create(remote));
        }
        if (!remoteAgents.isEmpty()) {
            log.info("A2A 远端子智能体已注册（{} 个）：{}", remoteAgents.size(),
                    remoteAgents.stream().map(RemoteAgent::name).toList());
        } else {
            // 名单为空也要出声：否则远端明明在名单里、聊天里却一个都用不了，且日志无迹可查
            log.info("A2A 远端子智能体：本次装配未接入任何远端（provider={}，名单为空）",
                    a2aSubagents.provider());
        }

        HarnessAgent agent = builder.build();
        log.info("HarnessAgent 已装配（model={}）", modelName);
        return agent;
    }

    private static String describe(RemoteAgent remote) {
        return remote.description() == null || remote.description().isBlank() ? remote.name() : remote.description();
    }

    /** 有可接入的远端时，在系统提示词末尾追加委派规则与远端子智能体清单 */
    private static String delegation(List<RemoteAgent> remoteAgents) {
        if (remoteAgents.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder()
                .append("\n\n当用户问题与下列某个远端子智能体的能力描述匹配时，先委派它处理")
                .append("（agent_spawn：agent_id 填该子智能体名称，task 传一句自然语言诉求，timeout_seconds 传 120），")
                .append("再基于返回结果回答；与所有子智能体能力都无关的问题不要委派。\n当前可用的远端子智能体：");
        for (RemoteAgent remote : remoteAgents) {
            text.append("\n- ").append(remote.name()).append("：").append(describe(remote));
        }
        return text.toString();
    }
}
