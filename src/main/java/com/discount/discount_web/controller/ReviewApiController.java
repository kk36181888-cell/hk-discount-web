package com.discount.discount_web.controller;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.model.ReviewFeedback;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.repository.ReviewFeedbackRepository;
import com.discount.discount_web.security.JwtUtil;
import com.discount.discount_web.service.AffiliateService;
import com.discount.discount_web.service.CloudinaryService;
import com.discount.discount_web.service.DateExtractor;
import com.discount.discount_web.service.DescriptionCleaner;
import com.discount.discount_web.service.ErrorAlertService;
import com.discount.discount_web.service.ImageRehostService;
import com.discount.discount_web.service.MerchantCoverageService;
import com.discount.discount_web.service.MerchantNames;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 🤖 背景審核與批核 API（受環境變數 REVIEW_API_KEY + X-Review-Key 標頭保護）
 * 供自動化 QA 定期檢查待審草稿及最新上架優惠、修正錯誤描述、批核上架或刪除無效推廣。
 */
@RestController
@RequestMapping("/api/review")
public class ReviewApiController {

    private static final Logger log = LoggerFactory.getLogger(ReviewApiController.class);
    private static final Set<String> VALID_CATEGORIES = Set.of("supermarket", "dining", "warehouse", "others");
    private static final Set<String> VALID_STATUSES = Set.of("PENDING", "PUBLISHED");
    private static final Set<String> VALID_SEVERITIES = Set.of("RULE", "FIX", "INFO");

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private ReviewFeedbackRepository reviewFeedbackRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private ImageRehostService imageRehostService;

    @Autowired
    private CloudinaryService cloudinaryService;

    @Autowired
    private ErrorAlertService errorAlertService;

    @Autowired
    private MerchantCoverageService merchantCoverageService;

    @Autowired
    private AffiliateService affiliateService;

    @Value("${daybuy.review.key:}")
    private String reviewKey;

    @Value("${daybuy.admin.username}")
    private String adminUsername;

    private boolean hasValidAdminCookie(HttpServletRequest request) {
        if (request == null || request.getCookies() == null) {
            return false;
        }
        for (Cookie cookie : request.getCookies()) {
            if ("DAYBUY_ADMIN_TOKEN".equals(cookie.getName())) {
                try {
                    String subject = jwtUtil.validateTokenAndGetUsername(cookie.getValue());
                    return JwtUtil.constantTimeEquals(adminUsername, subject);
                } catch (Exception e) {
                    return false;
                }
            }
        }
        return false;
    }

    private ResponseEntity<Map<String, Object>> authorize(String providedKey) {
        if (reviewKey == null || reviewKey.isBlank()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "review api disabled: REVIEW_API_KEY not configured"));
        }
        if (!JwtUtil.constantTimeEquals(reviewKey, providedKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "invalid review key"));
        }
        return null;
    }

    @GetMapping("/queue")
    public ResponseEntity<Map<String, Object>> queue(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            @RequestParam(required = false) Long sinceId,
            @RequestParam(defaultValue = "6") int hours) {

        ResponseEntity<Map<String, Object>> authError = authorize(providedKey);
        if (authError != null) {
            return authError;
        }

        int safeHours = Math.max(1, Math.min(hours, 168));
        LocalDateTime cutoff = LocalDateTime.now(Discount.HK_ZONE).minusHours(safeHours);

        List<Discount> all = discountRepository.findAllByOrderByIdDesc();
        int publishedCount = 0;
        int pendingCount = 0;
        int expiredCount = 0;
        int noImgCount = 0;
        long maxId = 0L;

        List<Map<String, Object>> pending = new ArrayList<>();
        List<Map<String, Object>> recentPublished = new ArrayList<>();

        for (Discount d : all) {
            if (d.getId() != null && d.getId() > maxId) {
                maxId = d.getId();
            }
            boolean expired = d.isExpired();
            boolean isPending = "PENDING".equals(d.getStatus());
            boolean noImg = d.getImageUrl() == null || d.getImageUrl().isBlank();
            if (expired) {
                expiredCount++;
            }
            if (noImg) {
                noImgCount++;
            }
            if (isPending) {
                pendingCount++;
                pending.add(toDto(d));
            } else if (!expired && d.isPublished()) {
                publishedCount++;
                boolean includeRecent;
                if (sinceId != null) {
                    includeRecent = d.getId() != null && d.getId() > sinceId;
                } else {
                    LocalDateTime ts = d.getCreatedAt() != null ? d.getCreatedAt() : d.getScrapedAt();
                    includeRecent = ts != null && !ts.isBefore(cutoff);
                }
                if (includeRecent) {
                    recentPublished.add(toDto(d));
                }
            }
        }

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("total", all.size());
        counts.put("published", publishedCount);
        counts.put("pending", pendingCount);
        counts.put("expired", expiredCount);
        counts.put("noImg", noImgCount);
        counts.put("maxId", maxId);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("counts", counts);
        body.put("coverage", merchantCoverageService.analyze(all).toMap());
        body.put("pending", pending);
        body.put("recentPublished", recentPublished);
        return ResponseEntity.ok(body);
    }

    /**
     * 📊 商戶覆蓋均衡與聯盟變現健康報告（支援 X-Review-Key 或管理員 Cookie）。
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            HttpServletRequest request) {

        boolean keyOk = reviewKey != null && !reviewKey.isBlank() && JwtUtil.constantTimeEquals(reviewKey, providedKey);
        boolean adminOk = hasValidAdminCookie(request);
        if (!keyOk && !adminOk) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "unauthorized: X-Review-Key header or admin session required"));
        }

        List<Discount> active = discountRepository.findAllPublished();
        MerchantCoverageService.CoverageReport report = merchantCoverageService.analyze(active);

        List<Map<String, Object>> affiliateList = new ArrayList<>();
        for (AffiliateService.PartnerStatus ps : affiliateService.getAllStatuses()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("slug", ps.slug());
            m.put("name", ps.name());
            m.put("envVar", ps.envVarName());
            m.put("configured", ps.configured());
            m.put("clicks", ps.clicks());
            affiliateList.add(m);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("coverage", report.toMap());
        body.put("affiliatesConfigured", affiliateService.countConfigured());
        body.put("affiliatesTotalClicks", affiliateService.totalClicks());
        body.put("affiliates", affiliateList);
        return ResponseEntity.ok(body);
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<Map<String, Object>> approve(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            @PathVariable Long id) {

        ResponseEntity<Map<String, Object>> authError = authorize(providedKey);
        if (authError != null) {
            return authError;
        }

        Discount d = discountRepository.findById(id).orElse(null);
        if (d == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "discount not found", "id", id));
        }

        int moved = imageRehostService.rehostDiscount(d);
        if (moved > 0) {
            log.info("API 批准 ID {} 前轉存咗 {} 張圖入 Cloudinary", id, moved);
        }
        if (d.getEndDate() == null && d.getPromoPeriod() != null && !d.getPromoPeriod().isBlank()) {
            DateExtractor.Result extracted = DateExtractor.extract(d.getPromoPeriod());
            if (extracted.endDate != null) {
                d.setEndDate(extracted.endDate);
            }
        }
        d.setMerchant(MerchantNames.canonical(trimToNull(d.getMerchant(), 255)));
        d.setDescription(sanitizeDescription(d.getDescription()));
        d.setStatus("PUBLISHED");
        if (d.getEndDate() == null || d.getCreatedAt() == null) {
            d.setCreatedAt(LocalDateTime.now(Discount.HK_ZONE));
        }
        Discount saved = discountRepository.save(d);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("approved", true);
        body.put("discount", toDto(saved));
        return ResponseEntity.ok(body);
    }

    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> update(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            @PathVariable Long id,
            @RequestBody Map<String, Object> patch) {

        ResponseEntity<Map<String, Object>> authError = authorize(providedKey);
        if (authError != null) {
            return authError;
        }

        Discount d = discountRepository.findById(id).orElse(null);
        if (d == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "discount not found", "id", id));
        }

        if (patch.containsKey("title")) {
            String title = trimToNull(asString(patch.get("title")), 255);
            if (title == null) {
                return ResponseEntity.badRequest().body(Map.of("error", "title cannot be blank"));
            }
            d.setTitle(title);
        }
        if (patch.containsKey("merchant")) {
            d.setMerchant(MerchantNames.canonical(trimToNull(asString(patch.get("merchant")), 255)));
        }
        if (patch.containsKey("category")) {
            String cat = trimToNull(asString(patch.get("category")), 50);
            if (cat == null || !VALID_CATEGORIES.contains(cat)) {
                return ResponseEntity.badRequest().body(Map.of("error", "invalid category"));
            }
            d.setCategory(cat);
        }
        if (patch.containsKey("promoPeriod")) {
            d.setPromoPeriod(trimToNull(asString(patch.get("promoPeriod")), 255));
        }
        if (patch.containsKey("endDate")) {
            String rawDate = asString(patch.get("endDate"));
            if (rawDate == null || rawDate.isBlank()) {
                d.setEndDate(null);
            } else {
                try {
                    d.setEndDate(LocalDate.parse(rawDate.trim()));
                } catch (DateTimeParseException e) {
                    return ResponseEntity.badRequest().body(Map.of("error", "invalid endDate format, expected yyyy-MM-dd"));
                }
            }
        }
        if (patch.containsKey("description")) {
            d.setDescription(sanitizeDescription(asString(patch.get("description"))));
        }
        if (patch.containsKey("terms")) {
            d.setTerms(trimToNull(asString(patch.get("terms")), 2000));
        }
        if (patch.containsKey("sourceName")) {
            d.setSourceName(trimToNull(asString(patch.get("sourceName")), 255));
        }
        if (patch.containsKey("sourceUrl")) {
            d.setSourceUrl(onlyHttpUrl(asString(patch.get("sourceUrl"))));
        }
        if (patch.containsKey("status")) {
            String status = trimToNull(asString(patch.get("status")), 20);
            if (status == null || !VALID_STATUSES.contains(status)) {
                return ResponseEntity.badRequest().body(Map.of("error", "invalid status"));
            }
            boolean republishingDateless = "PENDING".equals(d.getStatus())
                    && "PUBLISHED".equals(status)
                    && d.getEndDate() == null;
            d.setStatus(status);
            if (republishingDateless || d.getCreatedAt() == null) {
                d.setCreatedAt(LocalDateTime.now(Discount.HK_ZONE));
            }
        }

        Discount saved = discountRepository.save(d);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("updated", true);
        body.put("discount", toDto(saved));
        return ResponseEntity.ok(body);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Object>> delete(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            @PathVariable Long id) {

        ResponseEntity<Map<String, Object>> authError = authorize(providedKey);
        if (authError != null) {
            return authError;
        }

        Discount d = discountRepository.findById(id).orElse(null);
        if (d == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "discount not found", "id", id));
        }
        discountRepository.deleteById(id);
        cloudinaryService.deleteDiscountImagesAsync(List.of(d));
        return ResponseEntity.ok(Map.of("deleted", true, "id", id));
    }

    @PostMapping("/notify")
    public ResponseEntity<Map<String, Object>> notifySummary(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            @RequestBody Map<String, Object> payload) {

        ResponseEntity<Map<String, Object>> authError = authorize(providedKey);
        if (authError != null) {
            return authError;
        }

        String message = trimToNull(asString(payload.get("message")), 1800);
        if (message == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "message is required"));
        }
        boolean sent = errorAlertService.notifyInfo(message);
        return ResponseEntity.ok(Map.of("sent", sent));
    }

    /**
     * 🤝 共用回饋接口：支援以 X-Review-Key 或已登入嘅 DAYBUY_ADMIN_TOKEN cookie 讀取，
     * 讓入貨 AI 喺既有後台登入狀態下即可直接拉取最新審核回饋與規則。
     */
    @GetMapping("/feedback")
    public ResponseEntity<Map<String, Object>> listFeedback(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            @RequestParam(defaultValue = "false") boolean includeResolved,
            HttpServletRequest request) {

        boolean keyOk = reviewKey != null && !reviewKey.isBlank() && JwtUtil.constantTimeEquals(reviewKey, providedKey);
        boolean adminOk = hasValidAdminCookie(request);
        if (!keyOk && !adminOk) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "unauthorized: X-Review-Key header or admin session required"));
        }

        List<ReviewFeedback> rows = includeResolved
                ? reviewFeedbackRepository.findAllByOrderByResolvedAscIdDesc()
                : reviewFeedbackRepository.findByResolvedFalseOrderByIdDesc();
        List<Map<String, Object>> items = new ArrayList<>();
        for (ReviewFeedback fb : rows) {
            items.add(toFeedbackDto(fb));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("activeCount", reviewFeedbackRepository.countByResolvedFalse());
        body.put("items", items);
        return ResponseEntity.ok(body);
    }

    @PostMapping("/feedback")
    public ResponseEntity<Map<String, Object>> addFeedback(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            @RequestBody Map<String, Object> payload) {

        ResponseEntity<Map<String, Object>> authError = authorize(providedKey);
        if (authError != null) {
            return authError;
        }

        String message = trimToNull(asString(payload.get("message")), 2000);
        if (message == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "message is required"));
        }
        String rawSeverity = trimToNull(asString(payload.get("severity")), 20);
        String severity = (rawSeverity != null && VALID_SEVERITIES.contains(rawSeverity.toUpperCase()))
                ? rawSeverity.toUpperCase()
                : "FIX";
        String merchant = trimToNull(asString(payload.get("merchant")), 100);
        Long dealId = null;
        if (payload.get("dealId") != null && !String.valueOf(payload.get("dealId")).isBlank()) {
            try {
                dealId = Long.parseLong(String.valueOf(payload.get("dealId")).trim());
            } catch (NumberFormatException e) {
                return ResponseEntity.badRequest().body(Map.of("error", "invalid dealId"));
            }
        }

        ReviewFeedback fb = new ReviewFeedback();
        fb.setSeverity(severity);
        fb.setMerchant(merchant);
        fb.setDealId(dealId);
        fb.setMessage(message);
        fb.setResolved(false);
        ReviewFeedback saved = reviewFeedbackRepository.save(fb);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("created", true);
        body.put("feedback", toFeedbackDto(saved));
        return ResponseEntity.ok(body);
    }

    @PostMapping("/feedback/{id}/resolve")
    public ResponseEntity<Map<String, Object>> resolveFeedback(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            @PathVariable Long id) {

        ResponseEntity<Map<String, Object>> authError = authorize(providedKey);
        if (authError != null) {
            return authError;
        }

        ReviewFeedback fb = reviewFeedbackRepository.findById(id).orElse(null);
        if (fb == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "feedback not found", "id", id));
        }
        fb.setResolved(true);
        reviewFeedbackRepository.save(fb);
        return ResponseEntity.ok(Map.of("resolved", true, "id", id));
    }

    @DeleteMapping("/feedback/{id}")
    public ResponseEntity<Map<String, Object>> deleteFeedback(
            @RequestHeader(value = "X-Review-Key", required = false) String providedKey,
            @PathVariable Long id) {

        ResponseEntity<Map<String, Object>> authError = authorize(providedKey);
        if (authError != null) {
            return authError;
        }

        if (!reviewFeedbackRepository.existsById(id)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "feedback not found", "id", id));
        }
        reviewFeedbackRepository.deleteById(id);
        return ResponseEntity.ok(Map.of("deleted", true, "id", id));
    }

    private static Map<String, Object> toFeedbackDto(ReviewFeedback fb) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", fb.getId());
        m.put("severity", fb.getSeverity());
        m.put("merchant", fb.getMerchant());
        m.put("dealId", fb.getDealId());
        m.put("message", fb.getMessage());
        m.put("resolved", fb.isResolved());
        m.put("createdAt", fb.getCreatedAt() != null ? fb.getCreatedAt().toString() : null);
        return m;
    }

    private static Map<String, Object> toDto(Discount d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getId());
        m.put("status", d.getStatus());
        m.put("title", d.getTitle());
        m.put("merchant", d.getMerchantDisplay());
        m.put("rawMerchant", d.getMerchant());
        m.put("category", d.getCategory());
        m.put("promoPeriod", d.getPromoPeriod());
        m.put("endDate", d.getEndDate() != null ? d.getEndDate().toString() : null);
        m.put("expired", d.isExpired());
        m.put("description", d.getDescription());
        m.put("terms", d.getTerms());
        m.put("imageUrl", d.getImageUrl());
        m.put("additionalImages", d.getAdditionalImages());
        m.put("sourceName", d.getSourceName());
        m.put("sourceUrl", d.getSourceUrl());
        m.put("createdAt", d.getCreatedAt() != null ? d.getCreatedAt().toString() : null);
        m.put("scrapedAt", d.getScrapedAt() != null ? d.getScrapedAt().toString() : null);
        return m;
    }

    private static String sanitizeDescription(String html) {
        if (html == null) {
            return null;
        }
        String stripped = DescriptionCleaner.stripInternalMarkers(html);
        Safelist customSafelist = Safelist.relaxed().addAttributes(":all", "class");
        return Jsoup.clean(stripped, customSafelist);
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String trimToNull(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }

    private static String onlyHttpUrl(String url) {
        if (url == null) {
            return null;
        }
        String u = url.trim();
        if (u.startsWith("http://") || u.startsWith("https://")) {
            return u;
        }
        return null;
    }
}
