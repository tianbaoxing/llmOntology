package com.conca.ontology.a2a.dto;

import java.time.Instant;

/**
 * 连通测试结果：对名单里的一个远端执行一次取卡（按卡片要求携带凭证），按设计文档 5.5 归类。
 *
 * @param status 正常 / 凭证缺失 / 鉴权失败 / 权限不足 / 不可达 / 异常 / 鉴权方式不支持
 * @param message 平台提示
 * @param authRequirement 卡片声明的鉴权要求（以本次实时取得的卡片为准；取不到卡片时为名单里的记录）
 * @param credentialStatus 凭证是否已配置（未要求 / 已配置 / 缺失 / 不支持 / 未解析）
 * @param httpStatus 远端 HTTP 状态；连接失败为 0
 * @param checkedAt 测试时间
 * @param withCredential 本次请求是否携带了凭证
 */
public record A2aConnectivityDTO(String status, String message, String authRequirement, String credentialStatus,
        int httpStatus, Instant checkedAt, boolean withCredential) {

    public static final String OK = "正常";
    public static final String CREDENTIAL_MISSING = "凭证缺失";
    public static final String AUTH_FAILED = "鉴权失败";
    public static final String FORBIDDEN = "权限不足";
    public static final String UNREACHABLE = "不可达";
    public static final String ERROR = "异常";
    public static final String UNSUPPORTED = "鉴权方式不支持";
}
