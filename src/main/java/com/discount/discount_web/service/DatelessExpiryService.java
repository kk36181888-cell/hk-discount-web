package com.discount.discount_web.service;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * ⏰ 無結束日期優惠 45 日自動退回待審規則：
 * 前台對 endDate IS NULL 嘅優惠唔會自動隱藏，時間一長好易變萬年過期帖兼霸佔熱門位。
 * 每日凌晨 03:30 (香港時間) 自動掃描；為防 Render 免費方案凌晨休眠錯過排程，
 * 亦會喺應用啟動完成後及每日 /api/ingest/run 被喚醒時各補跑一次（冪等安全）。
 */
@Service
public class DatelessExpiryService {

    private static final Logger log = LoggerFactory.getLogger(DatelessExpiryService.class);
    public static final int MAX_DATELESS_DAYS = 45;
    public static final int EXPIRED_RETENTION_DAYS = 7;

    private final DiscountRepository discountRepository;
    private final CloudinaryService cloudinaryService;

    @Autowired
    public DatelessExpiryService(DiscountRepository discountRepository, CloudinaryService cloudinaryService) {
        this.discountRepository = discountRepository;
        this.cloudinaryService = cloudinaryService;
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Hong_Kong")
    public void scheduledDemote() {
        runAndLog("定時排程");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void demoteOnStartup() {
        try {
            runAndLog("啟動檢查");
        } catch (Exception e) {
            log.warn("啟動時檢查 45 日無日期優惠失敗: {}", e.getMessage());
        }
    }

    public int demoteNow() {
        return demoteStaleDatelessDeals(LocalDateTime.now(Discount.HK_ZONE));
    }

    private void runAndLog(String trigger) {
        int moved = demoteNow();
        if (moved > 0) {
            log.info("[{}] 無結束日期滿 {} 日自動退回待審：{} 則", trigger, MAX_DATELESS_DAYS, moved);
        }
        int purged = purgeOldExpiredDeals(Discount.todayHk());
        if (purged > 0) {
            log.info("[{}] 已自動清理過期超過 {} 日舊優惠：{} 則", trigger, EXPIRED_RETENTION_DAYS, purged);
        }
    }

    public int purgeOldExpiredDeals(LocalDate today) {
        LocalDate cutoff = today.minusDays(EXPIRED_RETENTION_DAYS);
        List<Discount> oldExpired = discountRepository.findExpiredBefore(cutoff);
        if (oldExpired.isEmpty()) {
            return 0;
        }
        discountRepository.deleteAll(oldExpired);
        if (cloudinaryService != null) {
            cloudinaryService.deleteDiscountImagesAsync(oldExpired);
        }
        return oldExpired.size();
    }

    public int demoteStaleDatelessDeals(LocalDateTime now) {
        LocalDateTime cutoff = now.minusDays(MAX_DATELESS_DAYS);
        List<Discount> stale = discountRepository.findStaleDatelessPublished(cutoff);
        for (Discount d : stale) {
            d.setStatus("PENDING");
            discountRepository.save(d);
        }
        return stale.size();
    }
}
