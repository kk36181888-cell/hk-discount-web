package com.discount.discount_web.service;

import com.discount.discount_web.model.AffiliateClickStat;
import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.AffiliateClickStatRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 💰 香港高轉化 Affiliate 聯盟變現服務：
 * - 所有聯盟連結透過 Render 環境變數配置（未設定＝前台自動隱藏，絕不輸出死連或假連）。
 * - 透過 /go/{slug} 統一跳轉並記錄非爬蟲點擊量，搭配 rel="sponsored noopener noreferrer" 符合 SEO 與 AdSense 規範。
 */
@Service
public class AffiliateService {

    public record Partner(
            String slug,
            String name,
            String badge,
            String headline,
            String description,
            String ctaLabel,
            String targetUrl,
            String envVarName,
            Set<String> merchants,
            Set<String> guidePaths
    ) {
        public boolean isConfigured() {
            return targetUrl != null && !targetUrl.isBlank();
        }

        public String goPath() {
            return "/go/" + slug;
        }
    }

    public record PartnerStatus(
            String slug,
            String name,
            String envVarName,
            boolean configured,
            long clicks
    ) {}

    private final Map<String, Partner> partnersBySlug = new LinkedHashMap<>();

    @Autowired(required = false)
    private AffiliateClickStatRepository clickStatRepository;

    public AffiliateService(
            @Value("${daybuy.affiliate.moneyhero-url:}") String moneyheroUrl,
            @Value("${daybuy.affiliate.foodpanda-url:}") String foodpandaUrl,
            @Value("${daybuy.affiliate.klook-url:}") String klookUrl,
            @Value("${daybuy.affiliate.hktvmall-url:}") String hktvmallUrl,
            @Value("${daybuy.affiliate.pns-url:}") String pnsUrl,
            @Value("${daybuy.affiliate.fortress-url:}") String fortressUrl,
            @Value("${daybuy.affiliate.watsons-url:}") String watsonsUrl,
            @Value("${daybuy.affiliate.trip-url:}") String tripUrl
    ) {
        register(new Partner(
                "moneyhero", "MoneyHero 信用卡", "信用卡迎新",
                "超市・網購・餐飲高回贈信用卡一覽",
                "比較全港最新現金回贈、里數及獨家迎新獎賞，配搭超市會員日慳上加慳。",
                "即睇最新信用卡回贈",
                sanitizeHttpsUrl(moneyheroUrl), "AFFILIATE_MONEYHERO_URL",
                Set.of(),
                Set.of("/guides/credit-card-rebate", "/guides/supermarket-bogo", "/guides/online-shopping")
        ));
        register(new Partner(
                "foodpanda", "foodpanda 香港", "外賣／自取",
                "foodpanda 外賣自取及 pandamart 限時優惠碼",
                "堂食以外想外賣自取或訂超市雜貨？即睇最新滿額減價與 pandapro 著數。",
                "睇 foodpanda 優惠",
                sanitizeHttpsUrl(foodpandaUrl), "AFFILIATE_FOODPANDA_URL",
                Set.of(),
                Set.of("/guides/delivery-savings", "/guides/fastfood-lunch")
        ));
        register(new Partner(
                "klook", "Klook 香港", "餐飲／玩樂",
                "Klook 香港自助餐、美食餐券及本地玩樂折扣",
                "精選人氣餐廳現金券、酒店自助餐買一送一及主題樂園門票優惠。",
                "去 Klook 搵餐飲著數",
                sanitizeHttpsUrl(klookUrl), "AFFILIATE_KLOOK_URL",
                Set.of(),
                Set.of("/guides/delivery-savings", "/guides/fastfood-lunch", "/guides/seasonal-shopping")
        ));
        register(new Partner(
                "hktvmall", "HKTVmall", "網購免運",
                "HKTVmall 超市日用品、電器及免運直送優惠",
                "重貨糧油、紙巾飲品及日韓零食一站式格價，配搭免運門檻更抵。",
                "去 HKTVmall 格價",
                sanitizeHttpsUrl(hktvmallUrl), "AFFILIATE_HKTVMALL_URL",
                Set.of("HKTVmall"),
                Set.of("/guides/online-shopping", "/guides/supermarket-bogo", "/guides/supermarket-tips", "/guides/drugstore-compare")
        ));
        register(new Partner(
                "pns", "PNS 百佳網購", "超市網店",
                "PNS 百佳網購最新滿額優惠碼及獨家減價",
                "直接入百佳官方網店對比折實價、免運門檻及易賞錢積分優惠。",
                "前往 PNS 百佳網購",
                sanitizeHttpsUrl(pnsUrl), "AFFILIATE_PNS_URL",
                Set.of("百佳"),
                Set.of("/guides/pns-codes", "/guides/supermarket-bogo", "/guides/online-shopping")
        ));
        register(new Partner(
                "fortress", "豐澤網店", "家電格價",
                "豐澤官方網店限時激減與信用卡回贈",
                "買冷氣、吸塵機、數碼家電前直接去官方網店核對最新折實價及存貨。",
                "前往豐澤官方網店",
                sanitizeHttpsUrl(fortressUrl), "AFFILIATE_FORTRESS_URL",
                Set.of("豐澤"),
                Set.of("/guides/online-shopping", "/guides/seasonal-shopping")
        ));
        register(new Partner(
                "watsons", "屈臣氏網店", "藥妝護理",
                "屈臣氏官方網店買二件特價與易賞錢優惠",
                "個人護理、護膚品及保健品網店獨家減價兼免運自取選項。",
                "前往屈臣氏官方網店",
                sanitizeHttpsUrl(watsonsUrl), "AFFILIATE_WATSONS_URL",
                Set.of("屈臣氏"),
                Set.of("/guides/drugstore-compare", "/guides/mannings-yuu")
        ));
        register(new Partner(
                "trip", "Trip.com", "旅遊／機票",
                "Trip.com 機票、酒店及香港 Staycation 優惠碼",
                "配搭高回贈外幣／網購信用卡預訂機票酒店，賺盡信用卡獎賞與會員折扣。",
                "睇 Trip.com 優惠",
                sanitizeHttpsUrl(tripUrl), "AFFILIATE_TRIP_URL",
                Set.of(),
                Set.of("/guides/credit-card-rebate", "/guides/seasonal-shopping")
        ));
    }

    private void register(Partner partner) {
        partnersBySlug.put(partner.slug(), partner);
    }

    public static String sanitizeHttpsUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (!trimmed.startsWith("https://") || trimmed.length() > 1500) {
            return "";
        }
        try {
            URI uri = URI.create(trimmed);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank()) {
                return "";
            }
            return trimmed;
        } catch (Exception e) {
            return "";
        }
    }

    public Optional<Partner> findConfiguredBySlug(String rawSlug) {
        if (rawSlug == null || rawSlug.isBlank()) {
            return Optional.empty();
        }
        Partner p = partnersBySlug.get(rawSlug.trim().toLowerCase(Locale.ROOT));
        if (p == null || !p.isConfigured()) {
            return Optional.empty();
        }
        return Optional.of(p);
    }

    public Partner findForMerchant(String canonicalMerchant) {
        if (canonicalMerchant == null || canonicalMerchant.isBlank()) {
            return null;
        }
        String canonical = MerchantNames.canonical(canonicalMerchant);
        for (Partner p : partnersBySlug.values()) {
            if (p.isConfigured() && p.merchants().contains(canonical)) {
                return p;
            }
        }
        return null;
    }

    public List<Partner> findForGuide(String guidePath) {
        if (guidePath == null || guidePath.isBlank()) {
            return List.of();
        }
        List<Partner> matched = new ArrayList<>();
        for (Partner p : partnersBySlug.values()) {
            if (p.isConfigured() && p.guidePaths().contains(guidePath)) {
                matched.add(p);
                if (matched.size() >= 3) {
                    break;
                }
            }
        }
        return matched;
    }

    public int countConfigured() {
        int count = 0;
        for (Partner p : partnersBySlug.values()) {
            if (p.isConfigured()) {
                count++;
            }
        }
        return count;
    }

    @Transactional
    public void recordClick(String slug) {
        if (clickStatRepository == null || slug == null || slug.isBlank()) {
            return;
        }
        String key = slug.trim().toLowerCase(Locale.ROOT);
        AffiliateClickStat stat = clickStatRepository.findById(key)
                .orElseGet(() -> new AffiliateClickStat(key, 0L, null));
        stat.setClickCount(stat.getClickCount() + 1L);
        stat.setLastClickedAt(LocalDateTime.now(Discount.HK_ZONE));
        clickStatRepository.save(stat);
    }

    public long totalClicks() {
        if (clickStatRepository == null) {
            return 0L;
        }
        long sum = 0L;
        for (AffiliateClickStat stat : clickStatRepository.findAll()) {
            sum += stat.getClickCount();
        }
        return sum;
    }

    public List<PartnerStatus> getAllStatuses() {
        Map<String, Long> clicksBySlug = new LinkedHashMap<>();
        if (clickStatRepository != null) {
            for (AffiliateClickStat s : clickStatRepository.findAll()) {
                clicksBySlug.put(s.getSlug(), s.getClickCount());
            }
        }
        List<PartnerStatus> list = new ArrayList<>();
        for (Partner p : partnersBySlug.values()) {
            list.add(new PartnerStatus(
                    p.slug(), p.name(), p.envVarName(), p.isConfigured(),
                    clicksBySlug.getOrDefault(p.slug(), 0L)
            ));
        }
        return list;
    }
}
