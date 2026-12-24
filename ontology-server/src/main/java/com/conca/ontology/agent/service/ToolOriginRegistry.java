package com.conca.ontology.agent.service;

import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * 工具归属登记：由装配方（本项目注册工具的那一侧）声明"这个工具是项目注册的"，
 * 替代按运行时实现类/包名反推工具来源（框架对来源没有稳定标记：
 * {@code @Tool} POJO 会被包成 ToolBase，而部分框架工具直接实现 AgentTool）。
 *
 * <p>分类规则见 AgentChatService#listToolsOf：MCP 走框架 isMcp 标志，
 * 登记过的名字为自定义工具，其余一律视为框架内置工具。
 *
 * @author tianbaoxing
 * @date 2026-12-24
 */
@Component
public class ToolOriginRegistry {

    private final Set<String> customTools = ConcurrentHashMap.newKeySet();

    /** 登记本项目注册的工具名（重复登记幂等，多实例装配共用） */
    public void recordCustom(Collection<String> names) {
        customTools.addAll(names);
    }

    /** 该工具名是否由本项目注册 */
    public boolean isCustom(String name) {
        return name != null && customTools.contains(name);
    }
}
