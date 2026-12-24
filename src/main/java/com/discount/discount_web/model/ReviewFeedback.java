package com.discount.discount_web.model;

import jakarta.persistence.*;
import org.hibernate.annotations.ColumnDefault;

import java.time.LocalDateTime;

/**
 * 🤝 AI 共用回饋紀錄：審核 AI（QA）發現入貨問題或新規則時寫入，
 * 入貨 AI 每輪開工前讀取 /daybuy-hq/feedback 或 GET /api/review/feedback 即自動跟進。
 */
@Entity
@Table(name = "review_feedback")
public class ReviewFeedback {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 20)
    private String severity;

    @Column(length = 100)
    private String merchant;

    private Long dealId;

    @Column(length = 2000, nullable = false)
    private String message;

    @ColumnDefault("false")
    private boolean resolved = false;

    private LocalDateTime createdAt;

    @PrePersist
    void ensureCreatedAt() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now(Discount.HK_ZONE);
        }
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }

    public String getMerchant() { return merchant; }
    public void setMerchant(String merchant) { this.merchant = merchant; }

    public Long getDealId() { return dealId; }
    public void setDealId(Long dealId) { this.dealId = dealId; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public boolean isResolved() { return resolved; }
    public void setResolved(boolean resolved) { this.resolved = resolved; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
