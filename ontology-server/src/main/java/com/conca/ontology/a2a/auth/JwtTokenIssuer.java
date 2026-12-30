package com.conca.ontology.a2a.auth;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import javax.crypto.spec.SecretKeySpec;

import org.jose4j.jws.JsonWebSignature;
import org.jose4j.jwt.JwtClaims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.conca.ontology.a2a.config.A2aProperties;

/**
 * JWT 签发：HS256，密钥与被调用方共享；声明 iss / sub = ontology-server，aud = 被调用方（卡片 name），
 * exp / iat / jti 必带，scope 与 on_behalf_of 可选。
 * 同一（aud + scope + 用户）的令牌在到期前 60 秒内复用，避免每次调用都签名。
 *
 * @author tianbaoxing
 * @date 2026-12-30
 */
@Component
public class JwtTokenIssuer {

    private static final Logger log = LoggerFactory.getLogger(JwtTokenIssuer.class);
    private static final String ISSUER = "ontology-server";
    private static final String HMAC_SHA256 = "HS256";
    private static final long TTL_SECONDS = 600;
    private static final long REUSE_MARGIN_SECONDS = 60;
    /** HS256 要求密钥不短于哈希输出长度（256 位 = 32 字节），否则 jose4j 拒绝签名 */
    private static final int MIN_SECRET_BYTES = 32;

    private record Cached(String token, long expiresAt) {
    }

    /** 共享密钥缺失或不合规时为 null */
    private final Key key;
    /** key 为 null 的原因（缺配置 / 长度不足），供启动日志与页面展示 */
    private final String unavailableReason;
    private final ConcurrentMap<String, Cached> cache = new ConcurrentHashMap<>();

    public JwtTokenIssuer(A2aProperties properties) {
        String secret = properties.jwtSecret() == null ? "" : properties.jwtSecret().trim();
        int bytes = secret.getBytes(StandardCharsets.UTF_8).length;
        if (secret.isEmpty()) {
            this.key = null;
            this.unavailableReason = "未配置共享密钥（环境变量 A2A_JWT_SECRET）";
        } else if (bytes < MIN_SECRET_BYTES) {
            // 密钥过短时不能签名，按「未配置」处理：启动照常，委派时把原因交给模型与运维
            this.key = null;
            this.unavailableReason = "共享密钥只有 " + bytes + " 字节，HS256 要求至少 " + MIN_SECRET_BYTES
                    + " 字节（256 位），请把 A2A_JWT_SECRET 换成至少 32 个 ASCII 字符";
        } else {
            this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HMACSHA256");
            this.unavailableReason = null;
        }
        if (key != null) {
            log.info("[A2A 凭证] JWT 签发已就绪：HS256，iss={}，ttl={}s", ISSUER, TTL_SECONDS);
        } else {
            log.warn("[A2A 凭证] {}：要 JWT 鉴权的远端仍会注册为子智能体，但委派时会被远端拒绝（401）",
                    unavailableReason);
        }
    }

    public boolean enabled() {
        return key != null;
    }

    /** 未启用时的原因（启用时为 null） */
    public String unavailableReason() {
        return unavailableReason;
    }

    /**
     * @param audience 被调用方标识（卡片 name）
     * @param scopes 卡片 security 中该方案要求的范围
     * @param onBehalfOf 发起本次调用的平台用户 ID，可为 null
     */
    public String issue(String audience, List<String> scopes, String onBehalfOf) {
        if (key == null) {
            throw new IllegalStateException("无法签发 A2A JWT：" + unavailableReason);
        }
        String scope = scopes == null || scopes.isEmpty() ? null : String.join(" ", scopes);
        String cacheKey = audience + "\u0000" + scope + "\u0000" + onBehalfOf;
        long now = System.currentTimeMillis() / 1000;
        Cached cached = cache.get(cacheKey);
        if (cached != null && cached.expiresAt() - REUSE_MARGIN_SECONDS > now) {
            return cached.token();
        }
        String token = sign(audience, scope, onBehalfOf);
        cache.put(cacheKey, new Cached(token, now + TTL_SECONDS));
        return token;
    }

    private String sign(String audience, String scope, String onBehalfOf) {
        JwtClaims claims = new JwtClaims();
        claims.setIssuer(ISSUER);
        claims.setSubject(ISSUER);
        claims.setAudience(audience);
        claims.setIssuedAtToNow();
        claims.setExpirationTimeMinutesInTheFuture(TTL_SECONDS / 60f);
        claims.setJwtId(UUID.randomUUID().toString());
        if (scope != null) {
            claims.setClaim("scope", scope);
        }
        if (onBehalfOf != null && !onBehalfOf.isBlank()) {
            claims.setClaim("on_behalf_of", onBehalfOf);
        }
        JsonWebSignature jws = new JsonWebSignature();
        jws.setPayload(claims.toJson());
        jws.setKey(key);
        jws.setHeader("typ", "JWT");
        jws.setAlgorithmHeaderValue(HMAC_SHA256);
        try {
            return jws.getCompactSerialization();
        } catch (org.jose4j.lang.JoseException e) {
            throw new IllegalStateException("签发 A2A JWT 失败：" + e.getMessage(), e);
        }
    }
}
