package com.conca.ontology.a2a.auth;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 调用某个远端时要携带的凭证（由 {@link CredentialProvider} 按卡片的鉴权要求解析）。
 * 页面与日志只展示 kind 与 message，不展示 headerValue。
 *
 * @param kind 凭证类型
 * @param headerName 放入的请求头名（BEARER 固定为 Authorization）
 * @param headerValue 请求头值
 * @param message 人类可读说明；MISSING / UNSUPPORTED 时为原因
 */
public record Credential(Kind kind, String headerName, String headerValue, String message) {

    public enum Kind {
        /** 远端未要求鉴权 */
        NONE,
        /** JWT Bearer（已签发） */
        BEARER,
        /** 远端要求鉴权但平台没有对应凭证 */
        MISSING,
        /** 远端要求的鉴权方式平台不支持 */
        UNSUPPORTED
    }

    public static final String AUTHORIZATION = "Authorization";

    public static Credential none() {
        return new Credential(Kind.NONE, null, null, "远端未要求鉴权");
    }

    public static Credential bearer(String token) {
        return new Credential(Kind.BEARER, AUTHORIZATION, "Bearer " + token, "JWT Bearer 已签发");
    }

    public static Credential missing(String message) {
        return new Credential(Kind.MISSING, null, null, message);
    }

    public static Credential unsupported(String message) {
        return new Credential(Kind.UNSUPPORTED, null, null, message);
    }

    /** 是否可以随请求发送 */
    public boolean sendable() {
        return kind == Kind.BEARER;
    }

    /** 附加到出站请求的请求头（没有则为空 Map） */
    public Map<String, String> headers() {
        Map<String, String> headers = new LinkedHashMap<>();
        if (headerName != null && headerValue != null) {
            headers.put(headerName, headerValue);
        }
        return headers;
    }
}
