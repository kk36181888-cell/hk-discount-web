package com.discount.discount_web.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 持久化後台登入失敗計數與鎖定時間，避免 Render 重啟或休眠喚醒後歸零。
 */
@Entity
@Table(name = "login_attempts")
public class LoginAttemptRecord {

    @Id
    @Column(length = 128)
    private String ip;

    private int failures;
    private long lockUntil;
    private long lastAttemptAt;

    public LoginAttemptRecord() {
    }

    public LoginAttemptRecord(String ip, int failures, long lockUntil, long lastAttemptAt) {
        this.ip = ip;
        this.failures = failures;
        this.lockUntil = lockUntil;
        this.lastAttemptAt = lastAttemptAt;
    }

    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }

    public int getFailures() { return failures; }
    public void setFailures(int failures) { this.failures = failures; }

    public long getLockUntil() { return lockUntil; }
    public void setLockUntil(long lockUntil) { this.lockUntil = lockUntil; }

    public long getLastAttemptAt() { return lastAttemptAt; }
    public void setLastAttemptAt(long lastAttemptAt) { this.lastAttemptAt = lastAttemptAt; }
}
