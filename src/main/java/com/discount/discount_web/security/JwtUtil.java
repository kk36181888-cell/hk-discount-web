package com.discount.discount_web.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class JwtUtil {

    // JWT signing key comes only from the JWT_SECRET environment variable; rotating it invalidates all old tokens.
    @Value("${JWT_SECRET:}")
    private String secret;

    // 登出吊銷清單（jti 或舊版整段 token -> 過期時間 epoch ms）；定期清理過期項目避免記憶體增長。
    // 註：屬記憶體內清單，Render 重啟後會清空；如需跨重啟即時作廢全部 token，請更換 JWT_SECRET。
    private final Map<String, Long> revokedTokens = new ConcurrentHashMap<>();

    @PostConstruct
    public void initSecret() {
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("JWT_SECRET is not set or shorter than 32 chars, refusing to start");
        }
    }

    private Key getSigningKey() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    // 生成 7 日有效期嘅 JWT Token（附唯一 jti，避免同一秒內登出再登入撞 token）
    public String generateToken(String username) {
        return Jwts.builder()
                .setId(UUID.randomUUID().toString())
                .setSubject(username)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 7L * 24 * 60 * 60 * 1000))
                .signWith(getSigningKey())
                .compact();
    }

    private static String revocationKey(Claims claims, String rawToken) {
        String jti = claims.getId();
        return (jti != null && !jti.isBlank()) ? jti : rawToken;
    }

    // 登出時吊銷單一 Token（只記錄未過期嘅有效 Token）
    public void revokeToken(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        long now = System.currentTimeMillis();
        pruneRevoked(now);
        try {
            Claims claims = Jwts.parserBuilder()
                    .setSigningKey(getSigningKey())
                    .build()
                    .parseClaimsJws(token)
                    .getBody();
            Date exp = claims.getExpiration();
            long expiresAt = exp != null ? exp.getTime() : now + 7L * 24 * 60 * 60 * 1000;
            if (expiresAt > now) {
                revokedTokens.put(revocationKey(claims, token), expiresAt);
            }
        } catch (Exception ignored) {
            // 無效或已過期 Token 本身唔會通過驗證，唔使記錄
        }
    }

    private void pruneRevoked(long now) {
        revokedTokens.entrySet().removeIf(entry -> entry.getValue() <= now);
    }

    // 驗證 Token，無效、已吊銷或過期會自動拋出 Exception
    public String validateTokenAndGetUsername(String token) {
        if (token == null || token.isBlank()) {
            throw new JwtException("Token is empty");
        }
        Claims claims = Jwts.parserBuilder()
                .setSigningKey(getSigningKey())
                .build()
                .parseClaimsJws(token)
                .getBody();
        String key = revocationKey(claims, token);
        long now = System.currentTimeMillis();
        Long revokedUntil = revokedTokens.get(key);
        if (revokedUntil != null) {
            if (revokedUntil > now) {
                throw new JwtException("Token has been revoked");
            }
            revokedTokens.remove(key);
        }
        return claims.getSubject();
    }

    // 🛡️ 常數時間字串比對（先取 SHA-256，避免洩漏長度或前綴時間差）
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digestA = md.digest(a.getBytes(StandardCharsets.UTF_8));
            byte[] digestB = md.digest(b.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(digestA, digestB);
        } catch (NoSuchAlgorithmException e) {
            return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
        }
    }
}