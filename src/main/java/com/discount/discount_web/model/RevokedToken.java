package com.discount.discount_web.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 持久化已登出／吊銷嘅 JWT（以 jti 為鍵，舊版無 jti 則存整段 token），
 * 避免 Render 重啟或休眠喚醒後失效。
 */
@Entity
@Table(name = "revoked_tokens")
public class RevokedToken {

    @Id
    @Column(length = 512)
    private String tokenKey;

    private long expiresAt;

    public RevokedToken() {
    }

    public RevokedToken(String tokenKey, long expiresAt) {
        this.tokenKey = tokenKey;
        this.expiresAt = expiresAt;
    }

    public String getTokenKey() { return tokenKey; }
    public void setTokenKey(String tokenKey) { this.tokenKey = tokenKey; }

    public long getExpiresAt() { return expiresAt; }
    public void setExpiresAt(long expiresAt) { this.expiresAt = expiresAt; }
}
