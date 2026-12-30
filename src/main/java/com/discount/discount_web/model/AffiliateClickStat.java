package com.discount.discount_web.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "affiliate_click_stats")
public class AffiliateClickStat {

    @Id
    @Column(length = 64)
    private String slug;

    @Column(nullable = false)
    private long clickCount = 0L;

    private LocalDateTime lastClickedAt;

    public AffiliateClickStat() {
    }

    public AffiliateClickStat(String slug, long clickCount, LocalDateTime lastClickedAt) {
        this.slug = slug;
        this.clickCount = clickCount;
        this.lastClickedAt = lastClickedAt;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public long getClickCount() {
        return clickCount;
    }

    public void setClickCount(long clickCount) {
        this.clickCount = clickCount;
    }

    public LocalDateTime getLastClickedAt() {
        return lastClickedAt;
    }

    public void setLastClickedAt(LocalDateTime lastClickedAt) {
        this.lastClickedAt = lastClickedAt;
    }
}
