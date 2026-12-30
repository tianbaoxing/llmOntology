package com.conca.ontology.a2a.discovery;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.a2a.spec.AgentCard;
import io.a2a.spec.HTTPAuthSecurityScheme;

/**
 * 远端智能体的鉴权要求，由卡片声明（securitySchemes / security）推导，不人工配置。
 *
 * 推导规则：
 * <ul>
 * <li>security 为空或不存在 → {@link Kind#NONE}，不带凭证</li>
 * <li>方案 type=http 且 scheme=bearer → {@link Kind#BEARER}，平台用共享密钥签发 JWT，aud 取卡片 name</li>
 * <li>security 中所有方案均为本平台不支持的方式（apiKey / oauth2 / openIdConnect / mutualTLS）→ {@link Kind#UNSUPPORTED}</li>
 * </ul>
 * security 的多个方案组之间是「或」的关系，取第一个本平台能满足的方案组。
 *
 * @param kind 鉴权方式
 * @param schemeName 卡片 securitySchemes 中的方案名
 * @param scopes 该方案要求的范围列表（写入令牌 scope）
 * @param reason UNSUPPORTED 时的说明
 */
public record AuthRequirement(Kind kind, String schemeName, List<String> scopes, String reason) {

    public enum Kind {
        /** 卡片未声明 security，不需要凭证 */
        NONE,
        /** http bearer：平台签发 JWT */
        BEARER,
        /** 卡片声明了本平台不支持的方式 */
        UNSUPPORTED,
        /** 来源没有提供卡片安全声明，需实时取卡后才能判断 */
        UNKNOWN
    }

    public static final AuthRequirement NONE = new AuthRequirement(Kind.NONE, null, List.of(), null);
    public static final AuthRequirement UNKNOWN = new AuthRequirement(Kind.UNKNOWN, null, List.of(), null);

    private static final String HTTP = "http";
    private static final String BEARER = "bearer";

    public AuthRequirement {
        scopes = scopes == null ? List.of() : List.copyOf(scopes);
    }

    /** 是否需要携带凭证 */
    public boolean required() {
        return kind == Kind.BEARER;
    }

    /** 页面展示用的简述 */
    public String summary() {
        return switch (kind) {
            case NONE -> "未要求鉴权";
            case BEARER -> "JWT Bearer" + (schemeName == null ? "" : "（" + schemeName + "）")
                    + (scopes.isEmpty() ? "" : "，范围 " + String.join(" ", scopes));
            case UNSUPPORTED -> "不支持的鉴权方式：" + reason;
            case UNKNOWN -> "尚未解析（实时取卡后判断）";
        };
    }

    public static AuthRequirement from(AgentCard card) {
        Map<String, Map<String, Object>> schemes = new LinkedHashMap<>();
        if (card.securitySchemes() != null) {
            card.securitySchemes().forEach((name, scheme) -> {
                if (scheme instanceof HTTPAuthSecurityScheme http) {
                    schemes.put(name, Map.of("type", http.getType(), "scheme", http.getScheme()));
                }
            });
        }
        return of(schemes, card.security());
    }

    /** Nacos 注册中心卡片：方案定义为 Map（type / scheme / bearerFormat） */
    public static AuthRequirement ofNacos(Map<String, ? extends Map<String, Object>> schemes,
            List<Map<String, List<String>>> security) {
        Map<String, Map<String, Object>> copy = new LinkedHashMap<>();
        if (schemes != null) {
            schemes.forEach((name, scheme) -> copy.put(name, new LinkedHashMap<>(scheme)));
        }
        return of(copy, security);
    }

    public static AuthRequirement of(Map<String, Map<String, Object>> schemes, List<Map<String, List<String>>> security) {
        if (security == null || security.isEmpty()) {
            return NONE;
        }
        List<String> unsupported = new ArrayList<>();
        for (Map<String, List<String>> group : security) {
            if (group == null) {
                continue;
            }
            for (Map.Entry<String, List<String>> entry : group.entrySet()) {
                Map<String, Object> scheme = schemes.get(entry.getKey());
                if (scheme == null) {
                    continue;
                }
                String type = str(scheme.get("type"));
                if (HTTP.equals(type) && BEARER.equalsIgnoreCase(str(scheme.get("scheme")))) {
                    return new AuthRequirement(Kind.BEARER, entry.getKey(),
                            entry.getValue() == null ? List.of() : entry.getValue(), null);
                }
                unsupported.add(entry.getKey() + "(" + type + ")");
            }
        }
        return new AuthRequirement(Kind.UNSUPPORTED, null, List.of(), String.join("、", unsupported));
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }
}
