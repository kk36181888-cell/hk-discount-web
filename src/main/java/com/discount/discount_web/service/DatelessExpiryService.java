package com.discount.discount_web.service;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * ⏰ 無結束日期優惠 45 日自動退回待審規則：
 * 前台對 endDate IS NULL 嘅優惠唔會自動隱藏，時間一長好易變萬年過期帖兼霸佔熱門位。
 * 每日凌晨 03:30 (香港時間) 自動掃描：任何 PUBLISHED、冇結束日期、且建立／上次上架已滿 45 日嘅優惠，
 * 自動轉回 PENDING（前台同 sitemap 即時隱藏，但保留喺後台待審，唔會誤刪）。
 */
@Service
public class DatelessExpiryService {

    public static final int MAX_DATELESS_DAYS = 45;

    private final DiscountRepository discountRepository;

    public DatelessExpiryService(DiscountRepository discountRepository) {
        this.discountRepository = discountRepository;
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Hong_Kong")
    public void scheduledDemote() {
        int moved = demoteStaleDatelessDeals(LocalDateTime.now());
        if (moved > 0) {
            System.out.println("⏰ 無結束日期滿 " + MAX_DATELESS_DAYS + " 日自動退回待審：" + moved + " 則");
        }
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
