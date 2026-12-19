package com.discount.discount_web.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.regex.Pattern;

/**
 * 📊 全站公開頁面共用 Google Analytics 4 評估 ID（從環境變數 GA_MEASUREMENT_ID 注入；留空＝停用）。
 * 僅接受合法 GA4 格式（G-XXXXXXXXXX），防止設定錯誤或注入風險。
 */
@ControllerAdvice
public class AnalyticsModelAdvice {

    private static final Pattern VALID_GA4_ID = Pattern.compile("^G-[A-Za-z0-9]{4,20}$");

    private final String gaMeasurementId;

    public AnalyticsModelAdvice(@Value("${daybuy.analytics.ga-id:}") String rawGaId) {
        this.gaMeasurementId = sanitizeGaId(rawGaId);
    }

    public static String sanitizeGaId(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        return VALID_GA4_ID.matcher(trimmed).matches() ? trimmed : "";
    }

    @ModelAttribute("gaMeasurementId")
    public String gaMeasurementId() {
        return gaMeasurementId;
    }
}
