package com.discount.discount_web.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 🚨 輕量錯誤告警服務：設定環境變數 ALERT_WEBHOOK_URL（支援 Discord / Slack Incoming Webhook）後，
 * 喺未處理異常或 Cloudinary 上載失敗時非同步推送通知；未設定時直接略過，唔會影響主流程。
 * 同一告警鍵每 60 秒最多發送一次，避免錯誤風暴洗版。
 */
@Service
public class ErrorAlertService {

    private static final Logger log = LoggerFactory.getLogger(ErrorAlertService.class);
    private static final long COOLDOWN_MS = 60_000L;

    private final String webhookUrl;
    private final HttpClient httpClient;
    private final Map<String, Long> lastSent = new ConcurrentHashMap<>();

    public ErrorAlertService(@Value("${daybuy.alert.webhook-url:}") String webhookUrl) {
        this.webhookUrl = webhookUrl == null ? "" : webhookUrl.trim();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public boolean isEnabled() {
        return !webhookUrl.isEmpty() && (webhookUrl.startsWith("https://") || webhookUrl.startsWith("http://"));
    }

    public void notifyError(String key, String message) {
        if (!isEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        Long previous = lastSent.get(key);
        if (previous != null && now - previous < COOLDOWN_MS) {
            return;
        }
        lastSent.put(key, now);
        if (lastSent.size() > 500) {
            lastSent.entrySet().removeIf(e -> now - e.getValue() >= COOLDOWN_MS);
        }

        sendWebhookPayload("[JetsoBanana Alert] " + (message == null ? "" : message));
    }

    /** 發送一般審核／系統匯報至 Discord / Slack Webhook（唔受錯誤冷卻限制）。 */
    public boolean notifyInfo(String message) {
        if (!isEnabled() || message == null || message.isBlank()) {
            return false;
        }
        sendWebhookPayload(message.trim());
        return true;
    }

    private void sendWebhookPayload(String rawText) {
        String text = rawText == null ? "" : rawText;
        if (text.length() > 1800) {
            text = text.substring(0, 1800) + "...";
        }
        String escaped = escapeJson(text);
        String payload = "{\"content\":\"" + escaped + "\",\"text\":\"" + escaped + "\"}";

        CompletableFuture.runAsync(() -> {
            try {
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(webhookUrl))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build();
                httpClient.send(req, HttpResponse.BodyHandlers.discarding());
            } catch (Exception e) {
                log.debug("發送 webhook 失敗: {}", e.getMessage());
            }
        });
    }

    private static String escapeJson(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
