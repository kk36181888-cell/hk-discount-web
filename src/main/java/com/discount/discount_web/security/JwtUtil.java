package com.discount.discount_web.security;

import com.discount.discount_web.model.RevokedToken;
import com.discount.discount_web.repository.RevokedTokenRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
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

    private static final Logger log = LoggerFactory.getLogger(JwtUtil.class);

    // JWT signing key comes only from the JWT_SECRET environment variable; rotating it invalidates all old tokens.
    @Value("${JWT_SECRET:}")
    private String secret;

    @Autowired(required = false)
    private RevokedTokenRepository revokedTokenRepository;

    // 登出吊銷清單快取（jti 或舊版整段 token -> 過期時間 epoch ms），並同步持久化至 revoked_tokens 表，
    // 確保 Render 重啟或休眠喚醒後仍有效，同時每次驗證唔使額外查 DB。
    private final Map<String, Long> revokedTokens = new ConcurrentHashMap<>();

    @PostConstruct
    public void initSecret() {
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("JWT_SECRET is not set or shorter than 32 chars, refusing to start");
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void loadRevokedTokensFromDb() {
        if (revokedTokenRepository == null) {
            return;
        }
        try {
            long now = System.currentTimeMillis();
            revokedTokenRepository.deleteByExpiresAtLessThanEqual(now);
            int loaded = 0;
            for (RevokedToken rt : revokedTokenRepository.findAll()) {
                if (rt.getExpiresAt() > now) {
                    revokedTokens.put(rt.getTokenKey(), rt.getExpiresAt());
                    loaded++;
                }
            }
            if (loaded > 0) {
                log.info("已從資料庫載入 {} 筆已吊銷 JWT", loaded);
            }
        } catch (Exception e) {
            log.warn("載入已吊銷 JWT 失敗: {}", e.getMessage());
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

    // 登出時吊銷單一 Token（只記錄未過期嘅有效 Token，並寫入資料庫）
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
                String key = revocationKey(claims, token);
                revokedTokens.put(key, expiresAt);
                if (revokedTokenRepository != null && key.length() <= 512) {
                    try {
                        revokedTokenRepository.save(new RevokedToken(key, expiresAt));
                    } catch (Exception dbEx) {
                        log.warn("寫入已吊銷 JWT 至資料庫失敗: {}", dbEx.getMessage());
                    }
                }
            }
        } catch (Exception ignored) {
            // 無效或已過期 Token 本身唔會通過驗證，唔使記錄
        }
    }

    private void pruneRevoked(long now) {
        revokedTokens.entrySet().removeIf(entry -> entry.getValue() <= now);
        if (revokedTokenRepository != null) {
            try {
                revokedTokenRepository.deleteByExpiresAtLessThanEqual(now);
            } catch (Exception ignored) {
                // 清理失敗唔阻住主流程
            }
        }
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