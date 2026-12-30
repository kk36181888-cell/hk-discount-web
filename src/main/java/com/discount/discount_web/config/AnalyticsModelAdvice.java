package com.discount.discount_web.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.regex.Pattern;

/**
 * 📊 全站公開頁面共用設定：
 * - Google Analytics 4 評估 ID（GA_MEASUREMENT_ID；留空＝停用）
 * - 公開 Telegram 著數頻道連結（TELEGRAM_CHANNEL_URL；僅接受 https://t.me/...）
 * - 預設品牌 Open Graph 分享圖網址（defaultOgImage）
 */
@ControllerAdvice
public class AnalyticsModelAdvice {

    private static final Pattern VALID_GA4_ID = Pattern.compile("^G-[A-Za-z0-9]{4,20}$");
    private static final Pattern VALID_TELEGRAM_URL = Pattern.compile("^https://(?:t\\.me|telegram\\.me)/[A-Za-z0-9_/+\\-]{3,120}$");

    private final String gaMeasurementId;
    private final String telegramChannelUrl;
    private final String defaultOgImage;

    public AnalyticsModelAdvice(
            @Value("${daybuy.analytics.ga-id:}") String rawGaId,
            @Value("${daybuy.social.telegram-url:}") String rawTelegramUrl,
            @Value("${daybuy.site.base-url:https://jetsobanana.com}") String rawSiteBaseUrl) {
        this.gaMeasurementId = sanitizeGaId(rawGaId);
        this.telegramChannelUrl = sanitizeTelegramUrl(rawTelegramUrl);
        String base = rawSiteBaseUrl == null ? "https://jetsobanana.com" : rawSiteBaseUrl.trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        this.defaultOgImage = base + "/og-default.png";
    }

    public static String sanitizeGaId(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        return VALID_GA4_ID.matcher(trimmed).matches() ? trimmed : "";
    }

    public static String sanitizeTelegramUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        return VALID_TELEGRAM_URL.matcher(trimmed).matches() ? trimmed : "";
    }

    @ModelAttribute("gaMeasurementId")
    public String gaMeasurementId() {
        return gaMeasurementId;
    }

    @ModelAttribute("telegramChannelUrl")
    public String telegramChannelUrl() {
        return telegramChannelUrl;
    }

    @ModelAttribute("defaultOgImage")
    public String defaultOgImage() {
        return defaultOgImage;
    }
}
