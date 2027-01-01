package com.discount.discount_web.service;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * ⚡ 事件驅動雲端審核觸發器：
 * 每當有新 PENDING 待審優惠入庫，防抖動等待 3 分鐘（等入貨 AI 一次過交齊當輪全部草稿），
 * 隨即呼叫 GitHub Actions workflow_dispatch 即時啟動「嚴格睇圖審核 (auto-review.yml)」，
 * 完全繞過 GitHub 免費排程（schedule）嘅 8 小時限頻延遲。
 * 未設定 GITHUB_DISPATCH_TOKEN 時安全停用，絕不影響存檔主流程。
 */
@Service
public class AutoReviewTriggerService {

    private static final Logger log = LoggerFactory.getLogger(AutoReviewTriggerService.class);

    private final String dispatchToken;
    private final String repo;
    private final String workflowFile;
    private final String ref;
    private final long debounceSeconds;
    private final HttpClient httpClient;
    private final ScheduledExecutorService scheduler;
    private ScheduledFuture<?> pendingTrigger;

    public AutoReviewTriggerService(
            @Value("${daybuy.review.github-token:}") String dispatchToken,
            @Value("${daybuy.review.github-repo:kk36181888-cell/hk-discount-web}") String repo,
            @Value("${daybuy.review.github-workflow:auto-review.yml}") String workflowFile,
            @Value("${daybuy.review.github-ref:main}") String ref,
            @Value("${daybuy.review.trigger-debounce-seconds:180}") long debounceSeconds) {
        this.dispatchToken = dispatchToken == null ? "" : dispatchToken.trim();
        this.repo = repo == null ? "" : repo.trim();
        this.workflowFile = workflowFile == null ? "auto-review.yml" : workflowFile.trim();
        this.ref = ref == null ? "main" : ref.trim();
        this.debounceSeconds = Math.max(1L, debounceSeconds);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .build();
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "auto-review-dispatch");
            t.setDaemon(true);
            return t;
        });
    }

    public boolean isEnabled() {
        return !dispatchToken.isEmpty() && !repo.isEmpty() && !workflowFile.isEmpty();
    }

    public String buildDispatchUrl() {
        return "https://api.github.com/repos/" + repo + "/actions/workflows/" + workflowFile + "/dispatches";
    }

    /**
     * 排程於 debounceSeconds（預設 180 秒）後觸發一次 workflow_dispatch；
     * 若期間又有新 PENDING 入庫會自動重置計時，合併成單次審核。
     */
    public synchronized boolean scheduleTrigger() {
        if (!isEnabled()) {
            return false;
        }
        if (pendingTrigger != null && !pendingTrigger.isDone()) {
            pendingTrigger.cancel(false);
        }
        pendingTrigger = scheduler.schedule(this::dispatchNow, debounceSeconds, TimeUnit.SECONDS);
        log.info("已排程於 {} 秒後自動觸發雲端睇圖審核（{}）", debounceSeconds, workflowFile);
        return true;
    }

    void dispatchNow() {
        if (!isEnabled()) {
            return;
        }
        try {
            String body = "{\"ref\":\"" + ref.replace("\"", "") + "\"}";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(buildDispatchUrl()))
                    .timeout(Duration.ofSeconds(12))
                    .header("Accept", "application/vnd.github+json")
                    .header("Authorization", "Bearer " + dispatchToken)
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "JetsoBanana-AutoReviewTrigger/1.0")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                log.info("已即時觸發雲端睇圖審核 workflow_dispatch (HTTP {})", resp.statusCode());
            } else {
                log.warn("觸發雲端審核 workflow_dispatch 失敗: HTTP {} {}", resp.statusCode(), resp.body());
            }
        } catch (Exception e) {
            log.warn("觸發雲端審核 workflow_dispatch 異常: {}", e.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }
}
