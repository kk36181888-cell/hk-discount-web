package com.discount.discount_web.service;

import com.discount.discount_web.model.Discount;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 📊 商戶覆蓋與貨量均衡監控：
 * - 追蹤香港第一梯隊高搜尋商戶（7-Eleven、萬寧、惠康、百佳、麥當勞、KFC、大家樂、大快活、AEON、屈臣氏、UNIQLO）有冇 0 則斷層。
 * - 偵測單一商戶佔比偏高（>= 25 則且佔全站 >= 15%），供後台管理與雲端自動審核（auto_review.py）收緊配額。
 */
@Service
public class MerchantCoverageService {

    public static final List<String> TIER1_MERCHANTS = List.of(
            "7-Eleven", "萬寧", "惠康", "百佳", "麥當勞", "KFC",
            "大家樂", "大快活", "AEON", "屈臣氏", "UNIQLO"
    );

    public static final int OVERREPRESENTED_MIN_COUNT = 25;
    public static final double OVERREPRESENTED_MIN_SHARE = 0.15;

    public record OverrepresentedMerchant(String merchant, int count, int sharePercent) {}

    public record CoverageReport(
            int totalActive,
            Map<String, Integer> merchantCounts,
            List<String> missingTier1,
            List<String> lowTier1,
            List<OverrepresentedMerchant> overrepresented
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("totalActive", totalActive);
            out.put("missingTier1", missingTier1);
            out.put("lowTier1", lowTier1);
            List<Map<String, Object>> overList = new ArrayList<>();
            for (OverrepresentedMerchant om : overrepresented) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("merchant", om.merchant());
                m.put("count", om.count());
                m.put("sharePercent", om.sharePercent());
                overList.add(m);
            }
            out.put("overrepresented", overList);
            out.put("merchantCounts", merchantCounts);
            return out;
        }
    }

    public CoverageReport analyze(List<Discount> activePublished) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int total = 0;
        if (activePublished != null) {
            for (Discount d : activePublished) {
                if (d == null || d.isExpired() || !d.isPublished()) {
                    continue;
                }
                total++;
                String canonical = MerchantNames.canonical(d.getMerchantDisplay());
                if (canonical != null && !canonical.isBlank()) {
                    counts.put(canonical, counts.getOrDefault(canonical, 0) + 1);
                }
            }
        }

        List<Map.Entry<String, Integer>> sortedEntries = new ArrayList<>(counts.entrySet());
        sortedEntries.sort((a, b) -> {
            int cmp = b.getValue().compareTo(a.getValue());
            return cmp != 0 ? cmp : a.getKey().compareTo(b.getKey());
        });
        Map<String, Integer> sortedCounts = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : sortedEntries) {
            sortedCounts.put(e.getKey(), e.getValue());
        }

        List<String> missingTier1 = new ArrayList<>();
        List<String> lowTier1 = new ArrayList<>();
        for (String t1 : TIER1_MERCHANTS) {
            int c = sortedCounts.getOrDefault(t1, 0);
            if (c == 0) {
                missingTier1.add(t1);
            } else if (c <= 2) {
                lowTier1.add(t1);
            }
        }

        List<OverrepresentedMerchant> overrepresented = new ArrayList<>();
        if (total > 0) {
            for (Map.Entry<String, Integer> e : sortedCounts.entrySet()) {
                int c = e.getValue();
                double share = (double) c / total;
                if (c >= OVERREPRESENTED_MIN_COUNT && share >= OVERREPRESENTED_MIN_SHARE) {
                    overrepresented.add(new OverrepresentedMerchant(
                            e.getKey(), c, (int) Math.round(share * 100.0)));
                }
            }
        }

        return new CoverageReport(total, sortedCounts, missingTier1, lowTier1, overrepresented);
    }
}
