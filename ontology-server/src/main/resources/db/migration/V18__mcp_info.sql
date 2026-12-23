-- MCP 端点注册表（P11）：/agents 页「MCP 管理」二级 Tab 维护，主智能体装配读取 enabled 行注册 Toolkit。
-- 对齐 V9 惯例：utf8mb4_bin 精确对齐 Java equals；created_at/updated_at 存 ISO-8601 原文保纳秒精度；
--   tools_cache 为可空 JSON（探测成功刷新，探测前为 NULL）；headers 预留鉴权头扩展（本期不启用，恒 NULL）。
-- transport：''=自动（Streamable HTTP 优先，失败退回 SSE）/ streamable / sse；
--   url 存完整端点地址（如 http://host:8765/mcp 或 http://host:8765/sse），SSE 兜底由服务端按 /sse 惯例推导。
-- last_status：unprobed（从未探测）/ ok（最近探测成功）/ fail（最近探测失败），仅诊断展示，不参与装配决策。
-- idx_updated_at 支撑管理列表「更新时间倒序」（同偏移定长 ISO，字典序 = 时间序）；uk_name 名称唯一。

CREATE TABLE mcp_info (
    mcp_id        VARCHAR(40)    NOT NULL COMMENT '端点 ID（mcp-<8位hex>，主键）',
    name          VARCHAR(30)    NOT NULL COMMENT '名称（1-30 字符，唯一，作 MCP 客户端名）',
    description   VARCHAR(200)   NOT NULL COMMENT '一句话描述（≤200 字符，空串=未填）',
    url           VARCHAR(500)   NOT NULL COMMENT '端点地址（http/https 完整地址，如 http://host:8765/mcp）',
    transport     VARCHAR(20)    NOT NULL DEFAULT '' COMMENT '传输方式：空=自动（Streamable 优先，SSE 兜底）/ streamable / sse',
    enabled       TINYINT(1)     NOT NULL DEFAULT 1 COMMENT '是否启用（0=停用，主智能体装配跳过）',
    headers       JSON           NULL COMMENT '请求头（预留鉴权扩展，本期不启用，恒 NULL）',
    tools_cache   JSON           NULL COMMENT '最近一次探测到的远端工具清单（展示用缓存）',
    last_status   VARCHAR(20)    NOT NULL DEFAULT 'unprobed' COMMENT '最近探测状态：unprobed / ok / fail',
    last_probe_at VARCHAR(64)    NULL COMMENT '最近探测时间 ISO-8601 原文（保纳秒，未探测为 NULL）',
    owner         VARCHAR(64)    NOT NULL COMMENT '创建者用户名',
    created_at    VARCHAR(64)    NOT NULL COMMENT '创建时间 ISO-8601 原文（保纳秒）',
    updated_at    VARCHAR(64)    NOT NULL COMMENT '更新时间 ISO-8601 原文（保纳秒，列表按此倒序）',
    PRIMARY KEY (mcp_id),
    UNIQUE KEY uk_name (name),
    KEY idx_updated_at (updated_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin
  COMMENT = 'MCP 端点注册表（管理页维护；主智能体装配读取 enabled 行注册，变更后驱逐模型级实例重建生效）';
