package com.discount.discount_web.controller;

import com.discount.discount_web.model.ContactMessage;
import com.discount.discount_web.model.Discount;
import com.discount.discount_web.model.LoginAttemptRecord;
import com.discount.discount_web.model.ReviewFeedback;
import com.discount.discount_web.repository.ContactMessageRepository;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.repository.LoginAttemptRepository;
import com.discount.discount_web.repository.ReviewFeedbackRepository;
import com.discount.discount_web.security.JwtUtil;
import com.discount.discount_web.service.AffiliateService;
import com.discount.discount_web.service.AutoReviewTriggerService;
import com.discount.discount_web.service.CloudinaryService;
import com.discount.discount_web.service.DateExtractor;
import com.discount.discount_web.service.DescriptionCleaner;
import com.discount.discount_web.service.ErrorAlertService;
import com.discount.discount_web.service.ImageRehostService;
import com.discount.discount_web.service.MerchantCoverageService;
import com.discount.discount_web.service.MerchantGrouping;
import com.discount.discount_web.service.MerchantNames;
import com.discount.discount_web.service.MerchantProfiles;
import com.discount.discount_web.service.SearchService;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriUtils;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Controller
public class PageController {

    private static final Logger log = LoggerFactory.getLogger(PageController.class);

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private ContactMessageRepository contactMessageRepository;

    @Autowired
    private ReviewFeedbackRepository reviewFeedbackRepository;

    @Autowired(required = false)
    private LoginAttemptRepository loginAttemptRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private CloudinaryService cloudinaryService;

    @Autowired
    private ImageRehostService imageRehostService;

    @Autowired
    private SearchService searchService;

    @Autowired
    private ErrorAlertService errorAlertService;

    @Autowired
    private AffiliateService affiliateService;

    @Autowired
    private MerchantCoverageService merchantCoverageService;

    @Autowired
    private AutoReviewTriggerService autoReviewTriggerService;

    @Value("${daybuy.admin.username}")
    private String adminUsername;

    @Value("${daybuy.admin.password}")
    private String rawAdminPassword;

    @Value("${daybuy.site.base-url:https://jetsobanana.com}")
    private String siteBaseUrl;

    // Render 喺雲端會自動設 RENDER=true 並經 Cloudflare 代理注入 True-Client-IP；本機/其他環境預設唔信任該 header。
    @Value("${daybuy.security.trust-render-headers:${RENDER:false}}")
    private boolean trustRenderHeaders;

    private String siteBase() {
        return siteBaseUrl.endsWith("/") ? siteBaseUrl.substring(0, siteBaseUrl.length() - 1) : siteBaseUrl;
    }

    private static String buildMetaDescription(Discount discount) {
        String title = discount.getTitle() == null ? "" : discount.getTitle().trim();
        String cleanedDesc = DescriptionCleaner.stripInternalMarkers(discount.getDescription());
        String plain = cleanedDesc == null ? "" : Jsoup.parse(cleanedDesc).text().replaceAll("\\s+", " ").trim();
        if (plain.isEmpty()) {
            return "JetsoBanana 最新著數情報：" + title + "。";
        }
        String summary = plain.length() > 140 ? plain.substring(0, 140) + "…" : plain;
        if (!title.isEmpty() && !summary.startsWith(title)) {
            String combined = title + "｜" + summary;
            return combined.length() > 160 ? combined.substring(0, 160) + "…" : combined;
        }
        return summary;
    }

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private String encodedAdminPassword;

    // 🛡️ 聯絡表單限流：同一 IP 每小時最多 10 次提交，擋洗版式灌水。
    // 正常訪客極少一小時內留超過兩次言，10 次係寬鬆上限；蜜罐已先擋 naive bot，
    // 呢度擋嘅係識避蜜罐但用同一 IP 狂 submit 嘅 flood。
    private static final int MAX_TRACKED_IPS = 10_000;
    private static final int MAX_CONTACT_PER_HOUR = 10;
    private static final long CONTACT_WINDOW_MS = 3600_000L;
    private final Map<String, ArrayDeque<Long>> contactSubmissions = new LinkedHashMap<>();

    private static final Pattern IP_LITERAL = Pattern.compile("^[0-9a-fA-F:.%]+$");

    // 🛡️ 只喺請求嚟自本機／內網／CGNAT 反向代理時先讀取代理 header，
    // 並喺 X-Forwarded-For 由右至左取最近一個非代理 IP，防止訪客偽造最左邊 header 繞過限流。
    String resolveClientIp(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (remote == null || remote.isBlank()) {
            return "unknown";
        }
        if (!isTrustedProxy(remote)) {
            return remote;
        }
        if (trustRenderHeaders) {
            String trueClientIp = request.getHeader("True-Client-IP");
            if (isValidIpLiteral(trueClientIp)) {
                return trueClientIp.trim();
            }
        }
        List<String> hops = new ArrayList<>();
        Enumeration<String> headers = request.getHeaders("X-Forwarded-For");
        while (headers != null && headers.hasMoreElements()) {
            String header = headers.nextElement();
            if (header == null || header.isBlank()) {
                continue;
            }
            for (String part : header.split(",")) {
                String candidate = part.trim();
                if (!candidate.isEmpty()) {
                    hops.add(candidate);
                }
            }
        }
        if (!hops.isEmpty()) {
            for (int i = hops.size() - 1; i >= 0; i--) {
                String hop = hops.get(i);
                if (!isTrustedProxy(hop)) {
                    return hop;
                }
            }
            return hops.get(hops.size() - 1);
        }
        return remote;
    }

    private static boolean isValidIpLiteral(String value) {
        return value != null && !value.isBlank() && IP_LITERAL.matcher(value.trim()).matches();
    }

    private static boolean isTrustedProxy(String ip) {
        if (!isValidIpLiteral(ip)) {
            return false;
        }
        try {
            InetAddress addr = InetAddress.getByName(ip.trim());
            if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress()) {
                return true;
            }
            byte[] b = addr.getAddress();
            if (b.length == 4) {
                // 100.64.0.0/10 (RFC 6598 CGNAT，常見於雲端內部代理)
                return (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64;
            }
            if (b.length == 16) {
                // fc00::/7 (IPv6 Unique Local)
                return (b[0] & 0xFE) == 0xFC;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean allowContact(String ip) {
        long now = System.currentTimeMillis();
        synchronized (contactSubmissions) {
            if (contactSubmissions.size() >= MAX_TRACKED_IPS && !contactSubmissions.containsKey(ip)) {
                evictExpiredContacts(now);
            }
            ArrayDeque<Long> times = contactSubmissions.computeIfAbsent(ip, k -> new ArrayDeque<>());
            while (!times.isEmpty() && now - times.peekFirst() > CONTACT_WINDOW_MS) {
                times.pollFirst();
            }
            if (times.size() >= MAX_CONTACT_PER_HOUR) {
                return false;
            }
            times.addLast(now);
            return true;
        }
    }

    private void evictExpiredContacts(long now) {
        Iterator<Map.Entry<String, ArrayDeque<Long>>> it = contactSubmissions.entrySet().iterator();
        while (it.hasNext()) {
            ArrayDeque<Long> times = it.next().getValue();
            while (!times.isEmpty() && now - times.peekFirst() > CONTACT_WINDOW_MS) {
                times.pollFirst();
            }
            if (times.isEmpty()) {
                it.remove();
            }
        }
        Iterator<Map.Entry<String, ArrayDeque<Long>>> overflow = contactSubmissions.entrySet().iterator();
        while (contactSubmissions.size() >= MAX_TRACKED_IPS && overflow.hasNext()) {
            overflow.next();
            overflow.remove();
        }
    }

    // 🛡️ 登入限流：同一 IP 連續 5 次失敗就鎖 15 分鐘，擋持續在線猜密碼（線程安全＋定期清理）
    private static final int MAX_LOGIN_ATTEMPTS = 5;
    private static final long LOGIN_LOCK_MS = 15 * 60 * 1000L;
    private final Map<String, LoginAttempt> loginAttempts = new ConcurrentHashMap<>();

    private static class LoginAttempt {
        int failures = 0;
        long lockUntil = 0;
        long lastAttemptAt = 0;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void loadLoginAttemptsFromDb() {
        if (loginAttemptRepository == null) {
            return;
        }
        try {
            long now = System.currentTimeMillis();
            List<String> expiredIps = new ArrayList<>();
            int loaded = 0;
            synchronized (loginAttempts) {
                for (LoginAttemptRecord r : loginAttemptRepository.findAll()) {
                    boolean lockExpired = r.getLockUntil() > 0 && now >= r.getLockUntil();
                    boolean staleFailures = r.getLockUntil() == 0 && now - r.getLastAttemptAt() > LOGIN_LOCK_MS;
                    if (lockExpired || staleFailures) {
                        expiredIps.add(r.getIp());
                    } else if (loginAttempts.size() < MAX_TRACKED_IPS) {
                        LoginAttempt a = new LoginAttempt();
                        a.failures = r.getFailures();
                        a.lockUntil = r.getLockUntil();
                        a.lastAttemptAt = r.getLastAttemptAt();
                        loginAttempts.put(r.getIp(), a);
                        loaded++;
                    }
                }
            }
            if (!expiredIps.isEmpty()) {
                loginAttemptRepository.deleteAllById(expiredIps);
            }
            if (loaded > 0) {
                log.info("已從資料庫載入 {} 筆登入限流紀錄", loaded);
            }
        } catch (Exception e) {
            log.warn("載入登入限流紀錄失敗: {}", e.getMessage());
        }
    }

    private void persistLoginAttempt(String ip, LoginAttempt attempt) {
        if (loginAttemptRepository == null || ip == null || ip.length() > 128) {
            return;
        }
        try {
            loginAttemptRepository.save(new LoginAttemptRecord(ip, attempt.failures, attempt.lockUntil, attempt.lastAttemptAt));
        } catch (Exception e) {
            log.debug("寫入登入限流紀錄失敗: {}", e.getMessage());
        }
    }

    private void deletePersistedLoginAttempt(String ip) {
        if (loginAttemptRepository == null || ip == null || ip.length() > 128) {
            return;
        }
        try {
            loginAttemptRepository.deleteById(ip);
        } catch (Exception e) {
            log.debug("刪除登入限流紀錄失敗: {}", e.getMessage());
        }
    }

    private boolean isLoginLocked(String ip, long now) {
        boolean shouldDelete = false;
        boolean locked = false;
        synchronized (loginAttempts) {
            LoginAttempt attempt = loginAttempts.get(ip);
            if (attempt == null) {
                return false;
            }
            if (now < attempt.lockUntil) {
                locked = true;
            } else if (attempt.lockUntil > 0 && now >= attempt.lockUntil) {
                loginAttempts.remove(ip);
                shouldDelete = true;
            }
        }
        if (shouldDelete) {
            deletePersistedLoginAttempt(ip);
        }
        return locked;
    }

    private boolean recordLoginFailure(String ip, long now) {
        boolean lockedNow = false;
        LoginAttempt snapshot = new LoginAttempt();
        synchronized (loginAttempts) {
            if (loginAttempts.size() >= MAX_TRACKED_IPS && !loginAttempts.containsKey(ip)) {
                evictExpiredLogins(now);
            }
            LoginAttempt attempt = loginAttempts.computeIfAbsent(ip, k -> new LoginAttempt());
            attempt.lastAttemptAt = now;
            attempt.failures++;
            if (attempt.failures >= MAX_LOGIN_ATTEMPTS) {
                attempt.lockUntil = now + LOGIN_LOCK_MS;
                attempt.failures = 0;
                lockedNow = true;
            }
            snapshot.failures = attempt.failures;
            snapshot.lockUntil = attempt.lockUntil;
            snapshot.lastAttemptAt = attempt.lastAttemptAt;
        }
        persistLoginAttempt(ip, snapshot);
        return lockedNow;
    }

    private void evictExpiredLogins(long now) {
        Iterator<Map.Entry<String, LoginAttempt>> it = loginAttempts.entrySet().iterator();
        while (it.hasNext()) {
            LoginAttempt a = it.next().getValue();
            boolean lockExpired = a.lockUntil > 0 && now >= a.lockUntil;
            boolean staleFailures = a.lockUntil == 0 && now - a.lastAttemptAt > LOGIN_LOCK_MS;
            if (lockExpired || staleFailures) {
                it.remove();
            }
        }
        Iterator<Map.Entry<String, LoginAttempt>> overflow = loginAttempts.entrySet().iterator();
        while (loginAttempts.size() >= MAX_TRACKED_IPS && overflow.hasNext()) {
            overflow.next();
            overflow.remove();
        }
    }

    @PostConstruct
    public void initSecurity() {
        this.encodedAdminPassword = passwordEncoder.encode(rawAdminPassword);
    }

    // 📄 2026-11-13：一頁睇晒 — 首頁／分類／搜尋／商戶頁一次過攞晒現行優惠，唔再分頁
    // （用戶投訴要逐頁撳第 2、3 頁先睇得晒）。1000 係上限唔係目標，現時全站得幾十張。
    // page 參數保留喺各路由簽名，舊 ?page=2 連結唔會爛（下面一律由第 0 頁攞晒）；
    // 分頁 block 喺 totalPages = 1 時自動隱藏，template 唔使改。
    private static final int ALL_PAGE_SIZE = 1000;

    @Value("${daybuy.page.size:24}")
    private int pageSize;

    private static Pageable allPage() {
        return PageRequest.of(0, ALL_PAGE_SIZE);
    }

    private Pageable listPage(int page) {
        int safeSize = Math.max(1, Math.min(pageSize, ALL_PAGE_SIZE));
        return PageRequest.of(Math.max(0, page), safeSize);
    }

    // 🔥 排序參數正規化：只認 latest / hot，其他一律當 latest
    private String normalizeSort(String sort) {
        return "hot".equals(sort) ? "hot" : "latest";
    } 

    // ==========================================
    // 🌐 前台分頁與搜尋路由
    // ==========================================
    @GetMapping("/")
    public String index(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "latest") String sort, Model model) {
        sort = normalizeSort(sort);
        Pageable pageable = allPage();
        Page<Discount> discountPage = "hot".equals(sort) ? discountRepository.findAllByOrderByViewCountDesc(pageable) : discountRepository.findAllByOrderByIdDesc(pageable);
        model.addAttribute("discountPage", discountPage);
        // 🏪 2026-11-14：首頁按商戶分組（用戶話扁平列表每日望落去好亂）——
        // grouped 旗只喺首頁設，分類／搜尋／商戶頁共用同一 template 但保持扁平列表。
        model.addAttribute("grouped", true);
        model.addAttribute("merchantGroups", MerchantGrouping.group(discountPage.getContent(), sort));
        List<Discount> allContent = discountPage.getContent();
        long endingSoonCount = allContent.stream()
                .filter(d -> d.getDaysRemaining() != null && d.getDaysRemaining() <= 3)
                .count();
        long bogoCount = allContent.stream()
                .filter(PageController::isBogoOrHalfPrice)
                .count();
        List<Discount> spotlightDeals = new ArrayList<>();
        for (Discount d : allContent) {
            if (d.getImageUrl() != null && !d.getImageUrl().isBlank()) {
                spotlightDeals.add(d);
                if (spotlightDeals.size() >= 4) {
                    break;
                }
            }
        }
        model.addAttribute("endingSoonCount", endingSoonCount);
        model.addAttribute("bogoCount", bogoCount);
        model.addAttribute("spotlightDeals", spotlightDeals);
        model.addAttribute("currentUrl", "/");
        model.addAttribute("searchKeyword", null);
        model.addAttribute("sort", sort);
        model.addAttribute("pageTitle", "JetsoBanana - 全港著數導航");
        model.addAttribute("pageDescription", "JetsoBanana - 為你搜羅全港最新超市、飲食、開倉大減價及著數優惠情報！每天更新，幫你慳到盡。");
        model.addAttribute("pageHeading", "最新著數優惠");
        model.addAttribute("pageHeadingIcon", "fa-solid fa-fire");
        model.addAttribute("canonicalUrl", siteBase() + "/");
        model.addAttribute("jsonLd", buildHomepageJsonLd());
        return "index";
    }

    @GetMapping("/ending-soon")
    public String endingSoon(@RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "latest") String sort,
                             Model model) {
        sort = normalizeSort(sort);
        List<Discount> matched = new ArrayList<>();
        for (Discount d : discountRepository.findAllPublished()) {
            if (d.getDaysRemaining() != null && d.getDaysRemaining() <= 3) {
                matched.add(d);
            }
        }
        if ("hot".equals(sort)) {
            matched.sort(Comparator.comparingInt(Discount::getViewCount).reversed()
                    .thenComparing(Comparator.comparing(Discount::getEndDate))
                    .thenComparing(Comparator.comparing(Discount::getId).reversed()));
        } else {
            matched.sort(Comparator.comparing(Discount::getEndDate)
                    .thenComparing(Comparator.comparing(Discount::getId).reversed()));
        }
        Pageable pageable = listPage(page);
        int start = (int) Math.min(pageable.getOffset(), matched.size());
        int end = Math.min(start + pageable.getPageSize(), matched.size());
        model.addAttribute("discountPage", new PageImpl<>(matched.subList(start, end), pageable, matched.size()));
        model.addAttribute("currentUrl", "/ending-soon");
        model.addAttribute("searchKeyword", null);
        model.addAttribute("sort", sort);
        model.addAttribute("pageTitle", "最後 3 日搶購・即將到期優惠 - JetsoBanana");
        model.addAttribute("pageDescription", "一次睇晒全港最後今日及 3 日內即將到期嘅超市、飲食、家電及日用品著數優惠，臨完前把握最後機會。");
        model.addAttribute("pageHeading", "最後 3 日搶購");
        model.addAttribute("pageHeadingIcon", "fa-solid fa-hourglass-half");
        model.addAttribute("canonicalUrl", siteBase() + "/ending-soon");
        return "index";
    }

    @GetMapping("/bogo")
    public String bogo(@RequestParam(defaultValue = "0") int page,
                       @RequestParam(defaultValue = "latest") String sort,
                       Model model) {
        sort = normalizeSort(sort);
        List<Discount> matched = new ArrayList<>();
        for (Discount d : discountRepository.findAllPublished()) {
            if (isBogoOrHalfPrice(d)) {
                matched.add(d);
            }
        }
        if ("hot".equals(sort)) {
            matched.sort(Comparator.comparingInt(Discount::getViewCount).reversed()
                    .thenComparing(Comparator.comparing(Discount::getId).reversed()));
        } else {
            matched.sort(Comparator.comparing(Discount::getId).reversed());
        }
        Pageable pageable = listPage(page);
        int start = (int) Math.min(pageable.getOffset(), matched.size());
        int end = Math.min(start + pageable.getPageSize(), matched.size());
        model.addAttribute("discountPage", new PageImpl<>(matched.subList(start, end), pageable, matched.size()));
        model.addAttribute("currentUrl", "/bogo");
        model.addAttribute("searchKeyword", null);
        model.addAttribute("sort", sort);
        model.addAttribute("pageTitle", "香港買一送一及半價激抵優惠專區 - JetsoBanana");
        model.addAttribute("pageDescription", "集中搜羅全港最新買一送一、第二件半價、5 折激減及萬寧出位價著數情報，每日更新。");
        model.addAttribute("pageHeading", "買一送一／半價專區");
        model.addAttribute("pageHeadingIcon", "fa-solid fa-tags");
        model.addAttribute("canonicalUrl", siteBase() + "/bogo");
        return "index";
    }

    private static final Pattern BOGO_STRONG_PATTERN = Pattern.compile(
            "買一送一|買1送1|買二送一|買2送1|第二件半價|第2件半價|半價|出位價|(?<![0-9０-９.])(?:5\\s*折|五折|50%(?!\\d))",
            Pattern.CASE_INSENSITIVE
    );

    public static boolean isBogoOrHalfPrice(Discount d) {
        if (d == null) {
            return false;
        }
        String title = d.getTitle() == null ? "" : d.getTitle();
        if (!title.isBlank() && BOGO_STRONG_PATTERN.matcher(title).find()) {
            return true;
        }
        String desc = d.getDescription() == null ? "" : Jsoup.parse(d.getDescription()).text();
        return !desc.isBlank() && BOGO_STRONG_PATTERN.matcher(desc).find();
    }

    @GetMapping("/saved")
    public String saved(Model model) {
        model.addAttribute("currentUrl", "/saved");
        model.addAttribute("canonicalUrl", siteBase() + "/saved");
        return "saved";
    }

    private static String[] suggestGuideForKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String k = keyword.toLowerCase(Locale.ROOT);
        if (k.contains("7-eleven") || k.contains("7-11") || k.contains("7仔")
                || k.contains("萬寧") || k.contains("mannings") || k.contains("aeon") || k.contains("永旺")) {
            return new String[]{"/guides/mannings-yuu", "萬寧出位價、AEON 週三新鮮日與 7-Eleven 著數攻略"};
        }
        if (k.contains("yuu") || k.contains("印花")) {
            return new String[]{"/guides/yuu-stamps", "點儲 yuu 印花先最抵？"};
        }
        if (k.contains("百佳") || k.contains("pns") || k.contains("惠康") || k.contains("超市")) {
            return new String[]{"/guides/supermarket-bogo", "香港超市買一送一及出位價搶購攻略"};
        }
        if (k.contains("屈臣氏") || k.contains("watsons") || k.contains("藥房") || k.contains("護膚") || k.contains("洗頭")) {
            return new String[]{"/guides/drugstore-compare", "屈臣氏、萬寧與藥房買個人護理用品格價攻略"};
        }
        if (k.contains("外賣") || k.contains("foodpanda") || k.contains("deliveroo") || k.contains("keeta")) {
            return new String[]{"/guides/delivery-savings", "香港外賣自取與堂食慳錢攻略"};
        }
        if (k.contains("麥當勞") || k.contains("kfc") || k.contains("大家樂") || k.contains("大快活") || k.contains("譚仔") || k.contains("午餐")) {
            return new String[]{"/guides/fastfood-lunch", "香港快餐平日午市 $40 以下慳錢攻略"};
        }
        if (k.contains("信用卡") || k.contains("回贈")) {
            return new String[]{"/guides/credit-card-rebate", "香港超市、餐飲與網購信用卡回贈揀卡攻略"};
        }
        return null;
    }

    @GetMapping("/search")
    public String search(@RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "latest") String sort, Model model) {
        String trimmedKeyword = keyword == null ? "" : keyword.trim();
        if (trimmedKeyword.isEmpty()) {
            return "redirect:/";
        }
        keyword = trimmedKeyword;
        sort = normalizeSort(sort);
        Pageable pageable = listPage(page);
        // 🔍 搜尋改行 SearchService：多欄位＋同義詞＋分類詞，唔再淨係逐字對標題同描述
        Page<Discount> searchResult = searchService.search(keyword, sort, pageable);
        model.addAttribute("discountPage", searchResult);
        if (searchResult.isEmpty()) {
            String[] guide = suggestGuideForKeyword(keyword);
            if (guide != null) {
                model.addAttribute("suggestedGuidePath", guide[0]);
                model.addAttribute("suggestedGuideLabel", guide[1]);
            }
        }
        model.addAttribute("currentUrl", "/search");
        model.addAttribute("searchKeyword", keyword);
        model.addAttribute("sort", sort);
        model.addAttribute("pageTitle", "搜尋「" + keyword + "」優惠結果 - JetsoBanana");
        model.addAttribute("pageDescription", "JetsoBanana 搜尋「" + keyword + "」相關香港最新著數優惠結果。");
        return "index";
    }

    @GetMapping("/supermarket")
    public String supermarket(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "latest") String sort, Model model) {
        sort = normalizeSort(sort);
        Pageable pageable = listPage(page);
        model.addAttribute("discountPage", "hot".equals(sort) ? discountRepository.findByCategoryOrderByViewCountDesc("supermarket", pageable) : discountRepository.findByCategoryOrderByIdDesc("supermarket", pageable));
        model.addAttribute("currentUrl", "/supermarket");
        model.addAttribute("searchKeyword", null);
        model.addAttribute("sort", sort);
        model.addAttribute("pageTitle", "超市著數優惠 - JetsoBanana");
        model.addAttribute("pageDescription", "搜羅全港最新超市及便利店優惠，包括惠康、百佳、優品360、Circle K 等最新減價情報。");
        model.addAttribute("pageHeading", "超市著數");
        model.addAttribute("pageHeadingIcon", "fa-solid fa-cart-shopping");
        model.addAttribute("canonicalUrl", siteBase() + "/supermarket");
        return "index";
    }
    
    @GetMapping("/dining")
    public String dining(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "latest") String sort, Model model) {
        sort = normalizeSort(sort);
        Pageable pageable = listPage(page);
        model.addAttribute("discountPage", "hot".equals(sort) ? discountRepository.findByCategoryOrderByViewCountDesc("dining", pageable) : discountRepository.findByCategoryOrderByIdDesc("dining", pageable));
        model.addAttribute("currentUrl", "/dining");
        model.addAttribute("searchKeyword", null);
        model.addAttribute("sort", sort);
        model.addAttribute("pageTitle", "飲食優惠 - JetsoBanana");
        model.addAttribute("pageDescription", "搜羅全港最新快餐及餐飲優惠，包括麥當勞、KFC、大家樂、大快活、必勝客等最新著數。");
        model.addAttribute("pageHeading", "飲食優惠");
        model.addAttribute("pageHeadingIcon", "fa-solid fa-utensils");
        model.addAttribute("canonicalUrl", siteBase() + "/dining");
        return "index";
    }
    
    @GetMapping("/warehouse")
    public String warehouse(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "latest") String sort, Model model) {
        sort = normalizeSort(sort);
        Pageable pageable = listPage(page);
        model.addAttribute("discountPage", "hot".equals(sort) ? discountRepository.findByCategoryOrderByViewCountDesc("warehouse", pageable) : discountRepository.findByCategoryOrderByIdDesc("warehouse", pageable));
        model.addAttribute("currentUrl", "/warehouse");
        model.addAttribute("searchKeyword", null);
        model.addAttribute("sort", sort);
        model.addAttribute("pageTitle", "家品開倉及減價優惠 - JetsoBanana");
        model.addAttribute("pageDescription", "搜羅全港最新家品及開倉大減價情報，包括宜家 IKEA、實惠、JHC 日本城等最新優惠。");
        model.addAttribute("pageHeading", "家品開倉");
        model.addAttribute("pageHeadingIcon", "fa-solid fa-box-open");
        model.addAttribute("canonicalUrl", siteBase() + "/warehouse");
        return "index";
    }
    
    @GetMapping("/others")
    public String others(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "latest") String sort, Model model) {
        sort = normalizeSort(sort);
        Pageable pageable = listPage(page);
        model.addAttribute("discountPage", "hot".equals(sort) ? discountRepository.findByCategoryOrderByViewCountDesc("others", pageable) : discountRepository.findByCategoryOrderByIdDesc("others", pageable));
        model.addAttribute("currentUrl", "/others");
        model.addAttribute("searchKeyword", null);
        model.addAttribute("sort", sort);
        model.addAttribute("pageTitle", "其他著數優惠 - JetsoBanana");
        model.addAttribute("pageDescription", "搜羅全港電器、運動、藥妝及其他生活著數情報，包括豐澤、屈臣氏、迪卡儂等最新優惠。");
        model.addAttribute("pageHeading", "其他著數");
        model.addAttribute("pageHeadingIcon", "fa-solid fa-gift");
        model.addAttribute("canonicalUrl", siteBase() + "/others");
        return "index";
    }

    @GetMapping("/faq")
    public String faq(Model model) {
        model.addAttribute("canonicalUrl", siteBase() + "/faq");
        return "faq";
    }

    // ==========================================
    // 📄 資訊頁（2026-10-27 新增：私隱政策／關於我們／聯絡我們／著數攻略）
    // ==========================================
    @GetMapping("/privacy")
    public String privacy(Model model) {
        model.addAttribute("canonicalUrl", siteBase() + "/privacy");
        return "privacy";
    }

    @GetMapping("/about")
    public String about(Model model) {
        model.addAttribute("canonicalUrl", siteBase() + "/about");
        return "about";
    }

    @GetMapping("/contact")
    public String contact(Model model) {
        model.addAttribute("sent", false);
        model.addAttribute("canonicalUrl", siteBase() + "/contact");
        return "contact";
    }

    @PostMapping("/contact")
    public String submitContact(@RequestParam(required = false) String name,
                                @RequestParam(required = false) String contact,
                                @RequestParam(required = false) String subject,
                                @RequestParam(required = false) String message,
                                @RequestParam(required = false) String website,
                                HttpServletRequest request,
                                Model model) {
        model.addAttribute("canonicalUrl", siteBase() + "/contact");
        // 🛡️ 蜜罐欄：正常訪客唔會填 website 呢格，填咗就當機械人，直接當成功但唔儲存。
        // 蜜罐提交唔計入限流，免得 bot 用假提交塞爆同一 IP 嘅額度。
        if (website != null && !website.isBlank()) {
            model.addAttribute("sent", true);
            return "contact";
        }
        // 🛡️ 限流：超額就當表單錯誤退回，唔儲存，訪客遲啲再試就得。
        if (!allowContact(resolveClientIp(request))) {
            model.addAttribute("sent", false);
            model.addAttribute("error", true);
            model.addAttribute("formName", name);
            model.addAttribute("formContact", contact);
            model.addAttribute("formSubject", subject);
            model.addAttribute("formMessage", message);
            return "contact";
        }
        String cleanSubject = subject == null ? "" : subject.trim();
        String cleanMessage = message == null ? "" : message.trim();
        if (cleanSubject.isEmpty() || cleanMessage.isEmpty()) {
            model.addAttribute("sent", false);
            model.addAttribute("error", true);
            model.addAttribute("formName", name);
            model.addAttribute("formContact", contact);
            model.addAttribute("formSubject", subject);
            model.addAttribute("formMessage", message);
            return "contact";
        }
        // 🛡️ 攔截明顯英文 SEO／IG 增粉垃圾廣告（同蜜罐一樣靜默當成功，唔存 DB 亦唔洗 Discord 版）
        if (isLikelyContactSpam(cleanSubject, cleanMessage)) {
            model.addAttribute("sent", true);
            return "contact";
        }
        ContactMessage cm = new ContactMessage();
        cm.setName(trimToNull(name, 200));
        cm.setContact(trimToNull(contact, 200));
        cm.setSubject(cleanSubject.length() > 200 ? cleanSubject.substring(0, 200) : cleanSubject);
        cm.setMessage(cleanMessage.length() > 2000 ? cleanMessage.substring(0, 2000) : cleanMessage);
        ContactMessage savedMsg = contactMessageRepository.save(cm);
        String senderTag = savedMsg.getName() != null ? "（" + savedMsg.getName() + "）" : "";
        errorAlertService.notifyError("contact-msg:" + savedMsg.getId(),
                "📬 新訪客留言" + senderTag + "：" + savedMsg.getSubject());
        model.addAttribute("sent", true);
        return "contact";
    }

    private static boolean isLikelyContactSpam(String subject, String message) {
        String combined = (subject + " " + message).toLowerCase(Locale.ROOT);
        for (String marker : List.of(
                "instagram growth", "instagrow", "buy followers",
                "first page of google", "google's first page", "google’s first page",
                "seo proposal", "seo services", "rank your website")) {
            if (combined.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    @GetMapping("/guides")
    public String guides(Model model) {
        model.addAttribute("canonicalUrl", siteBase() + "/guides");
        return "guides";
    }

    private void addGuideMeta(Model model, String path, String title, String description) {
        String canonical = siteBase() + path;
        model.addAttribute("canonicalUrl", canonical);
        model.addAttribute("jsonLd", buildGuideJsonLd(title, description, canonical));
        model.addAttribute("guideAffiliates", affiliateService.findForGuide(path));
    }

    @GetMapping("/guides/yuu-stamps")
    public String guideYuu(Model model) {
        addGuideMeta(model, "/guides/yuu-stamps", "點儲 yuu 印花先最抵？", "點儲 yuu 印花先最抵？三個實用習慣幫你唔會嘥咗印花。");
        return "guide-yuu";
    }

    @GetMapping("/guides/pns-codes")
    public String guidePns(Model model) {
        addGuideMeta(model, "/guides/pns-codes", "網購優惠碼點用先唔會用錯？", "網購優惠碼點用先唔會用錯？落單前對清楚入碼位置、門檻計算同有效期。");
        return "guide-pns";
    }

    @GetMapping("/guides/supermarket-tips")
    public String guideTips(Model model) {
        addGuideMeta(model, "/guides/supermarket-tips", "超市格價 5 個習慣", "超市格價 5 個習慣：計單位價、睇到期日、比較會員價同原價。");
        return "guide-tips";
    }

    @GetMapping("/guides/supermarket-bogo")
    public String guideSupermarketBogo(Model model) {
        addGuideMeta(model, "/guides/supermarket-bogo", "香港超市買一送一及出位價搶購攻略", "掌握惠康、百佳、優品360、萬寧每週換期節奏、門市與網購價差及囤貨清單。");
        return "guide-supermarket-bogo";
    }

    @GetMapping("/guides/fastfood-lunch")
    public String guideFastfoodLunch(Model model) {
        addGuideMeta(model, "/guides/fastfood-lunch", "香港快餐平日午市 $40 以下慳錢攻略", "整理大家樂、大快活、麥當勞、KFC 及必勝客平日超值餐、App 優惠券與時段貼士。");
        return "guide-fastfood-lunch";
    }

    @GetMapping("/guides/mannings-yuu")
    public String guideManningsYuu(Model model) {
        addGuideMeta(model, "/guides/mannings-yuu", "萬寧出位價、AEON 週三新鮮日與 7-Eleven 著數攻略", "一次掌握香港三大高頻優惠週期、yuu 儲分技巧同防伏重點。");
        return "guide-mannings-yuu";
    }

    @GetMapping("/guides/credit-card-rebate")
    public String guideCreditCardRebate(Model model) {
        addGuideMeta(model, "/guides/credit-card-rebate", "香港超市、餐飲與網購信用卡回贈揀卡攻略", "分清簽賬類別、回贈上限、電子錢包條款與會員日疊加技巧，日常消費慳到盡。");
        return "guide-credit-card-rebate";
    }

    @GetMapping("/guides/delivery-savings")
    public String guideDeliverySavings(Model model) {
        addGuideMeta(model, "/guides/delivery-savings", "香港外賣自取與堂食慳錢攻略（避開加價同運費）", "對比平台標價與門市價差、善用商戶自家 App 自取優惠、避開運費平台費同揀啱時段食得更抵。");
        return "guide-delivery-savings";
    }

    @GetMapping("/guides/online-shopping")
    public String guideOnlineShopping(Model model) {
        addGuideMeta(model, "/guides/online-shopping", "香港網購免運費與湊單慳錢攻略（超市、家電、家品）", "掌握免運門檻、重貨送貨 vs 門市自取、優惠碼疊加次序及網購家電家品防伏重點。");
        return "guide-online-shopping";
    }

    @GetMapping("/guides/drugstore-compare")
    public String guideDrugstoreCompare(Model model) {
        addGuideMeta(model, "/guides/drugstore-compare", "屈臣氏、萬寧與藥房買個人護理用品格價攻略", "比較連鎖店會員優惠、贈品回贈、買二件平均價同藥房入貨注意事項。");
        return "guide-drugstore-compare";
    }

    @GetMapping("/guides/seasonal-shopping")
    public String guideSeasonalShopping(Model model) {
        addGuideMeta(model, "/guides/seasonal-shopping", "香港節日辦年貨、盆菜與開倉掃貨時間表攻略", "掌握冬至新年盆菜早鳥期、禮盒入手時機、換季開倉月份與防伏預算技巧。");
        return "guide-seasonal-shopping";
    }

    // ==========================================
    // 🏪 商戶專頁
    // ==========================================
    @GetMapping("/merchants")
    public String merchants(Model model) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Discount d : discountRepository.findAllPublished()) {
            // 🏪 按 canonical 名分組：JHC 同 JHC 真好城只出一個入口
            String m = MerchantNames.canonical(d.getMerchantDisplay());
            if (m != null && !m.isBlank()) { counts.put(m, counts.getOrDefault(m, 0) + 1); }
        }
        List<Map.Entry<String, Integer>> merchantList = new ArrayList<>(counts.entrySet());
        merchantList.sort((a, b) -> b.getValue().compareTo(a.getValue()));
        model.addAttribute("merchantList", merchantList);
        model.addAttribute("currentUrl", "/merchants");
        model.addAttribute("canonicalUrl", siteBase() + "/merchants");
        return "merchants";
    }

    @GetMapping("/merchant/{name}")
    public String merchant(@PathVariable String name, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "latest") String sort, Model model) {
        sort = normalizeSort(sort);
        // 🏪 商戶名正規化：同首頁分組／商戶一覽共用 MerchantNames.canonical，並支援「其他商戶」分組
        String canonicalName = MerchantNames.canonical(name);
        if (canonicalName == null || canonicalName.isBlank()) {
            return "redirect:/merchants";
        }
        boolean isUnknown = MerchantGrouping.UNKNOWN_MERCHANT.equals(canonicalName);
        String canonicalLower = canonicalName.toLowerCase(Locale.ROOT);
        String rawLower = name.trim().toLowerCase(Locale.ROOT);
        List<Discount> matched = new ArrayList<>();
        for (Discount d : discountRepository.findAllPublished()) {
            String display = MerchantNames.canonical(d.getMerchantDisplay());
            if (isUnknown) {
                if (display == null || display.isBlank()) {
                    matched.add(d);
                }
            } else {
                boolean merchantMatch = canonicalName.equals(display);
                String titleLower = d.getTitle() == null ? "" : d.getTitle().toLowerCase(Locale.ROOT);
                boolean titleMatch = !titleLower.isEmpty() && (titleLower.contains(canonicalLower) || (!rawLower.isEmpty() && titleLower.contains(rawLower)));
                if (merchantMatch || titleMatch) {
                    matched.add(d);
                }
            }
        }
        if ("hot".equals(sort)) {
            matched.sort(Comparator.comparingInt(Discount::getViewCount).reversed()
                    .thenComparing(Comparator.comparing(Discount::getId).reversed()));
        } else {
            matched.sort(Comparator.comparing(Discount::getId).reversed());
        }
        Pageable pageable = listPage(page);
        int start = (int) Math.min(pageable.getOffset(), matched.size());
        int end = Math.min(start + pageable.getPageSize(), matched.size());
        Page<Discount> result = new PageImpl<>(matched.subList(start, end), pageable, matched.size());
        model.addAttribute("discountPage", result);
        model.addAttribute("currentUrl", "/merchant/" + canonicalName);
        model.addAttribute("searchKeyword", null);
        model.addAttribute("sort", sort);
        model.addAttribute("merchantName", canonicalName);
        model.addAttribute("merchantProfile", MerchantProfiles.find(canonicalName));
        model.addAttribute("merchantAffiliate", affiliateService.findForMerchant(canonicalName));
        model.addAttribute("pageTitle", canonicalName + " 全部優惠 - JetsoBanana");
        model.addAttribute("pageDescription", "一次睇晒 " + canonicalName + " 最新香港著數優惠情報，每日更新。");
        model.addAttribute("canonicalUrl", siteBase() + "/merchant/" + UriUtils.encodePathSegment(canonicalName, StandardCharsets.UTF_8));
        return "index";
    }

    // ==========================================
    // 📄 詳情頁
    // ==========================================
    private boolean isAdminRequest(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie cookie : cookies) {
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

    @GetMapping("/discount/{id}")
    public String discountDetail(@PathVariable Long id, HttpServletRequest request, Model model) {
        Discount discount = discountRepository.findById(id).orElse(null);
        if (discount == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "搵唔到呢個優惠");
        }
        if (!discount.isPublished()) {
            if (!isAdminRequest(request)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "搵唔到呢個優惠");
            }
        } else if (!isBotUserAgent(request.getHeader("User-Agent"))) {
            discountRepository.incrementViewCount(id);
            discount.setViewCount(discount.getViewCount() + 1);
        }
        // 🛡️ 雙重防線：不論公開定草稿預覽，輸出 th:utext 前一律經 Jsoup 消毒，防止繞過後台直接寫 DB 造成 XSS
        model.addAttribute("renderedDescription", sanitizeDescription(discount.getDescription()));
        
        List<String> extraImages = new ArrayList<>();
        if (discount.getAdditionalImages() != null && !discount.getAdditionalImages().trim().isEmpty()) {
            String[] urls = discount.getAdditionalImages().split("\\r?\\n");
            for (String url : urls) {
                if (!url.trim().isEmpty()) {
                    extraImages.add(Discount.optimizeCloudinaryUrl(url.trim(), "f_auto,q_auto,w_1200,c_limit"));
                }
            }
        }
        
        List<Discount> relatedDiscounts = findSmartRelatedDiscounts(discount);
        String metaDesc = buildMetaDescription(discount);
        String canonical = siteBase() + "/discount/" + discount.getId();
        
        model.addAttribute("discount", discount);
        model.addAttribute("dealAffiliate", affiliateService.findForMerchant(discount.getMerchantDisplay()));
        model.addAttribute("extraImages", extraImages);
        model.addAttribute("relatedDiscounts", relatedDiscounts);
        model.addAttribute("metaDescription", metaDesc);
        model.addAttribute("canonicalUrl", canonical);
        model.addAttribute("jsonLd", buildDetailJsonLd(discount, metaDesc, canonical));
        return "detail"; 
    }

    /**
     * 詳情頁智能推薦：同商戶優先 → 同分類補位 → 最新公開優惠兜底（最多 3 則）。
     */
    private List<Discount> findSmartRelatedDiscounts(Discount current) {
        List<Discount> allPublished = discountRepository.findAllPublished();
        String currentMerchant = MerchantNames.canonical(current.getMerchantDisplay());
        String currentCategory = current.getCategory();
        Long currentId = current.getId();

        List<Discount> sameMerchant = new ArrayList<>();
        List<Discount> sameCategory = new ArrayList<>();
        List<Discount> fallback = new ArrayList<>();

        for (Discount candidate : allPublished) {
            if (candidate.getId() != null && candidate.getId().equals(currentId)) {
                continue;
            }
            String candMerchant = MerchantNames.canonical(candidate.getMerchantDisplay());
            if (currentMerchant != null && !currentMerchant.isBlank() && currentMerchant.equals(candMerchant)) {
                if (sameMerchant.size() < 3) {
                    sameMerchant.add(candidate);
                }
            } else if (currentCategory != null && !currentCategory.isBlank() && currentCategory.equals(candidate.getCategory())) {
                if (sameCategory.size() < 3) {
                    sameCategory.add(candidate);
                }
            } else if (fallback.size() < 3) {
                fallback.add(candidate);
            }
        }

        List<Discount> result = new ArrayList<>(3);
        for (Discount d : sameMerchant) {
            if (result.size() < 3) result.add(d);
        }
        for (Discount d : sameCategory) {
            if (result.size() < 3) result.add(d);
        }
        for (Discount d : fallback) {
            if (result.size() < 3) result.add(d);
        }
        return result;
    }

    private static boolean isBotUserAgent(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return false;
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        for (String marker : List.of(
                "bot", "crawler", "spider", "slurp", "bingpreview",
                "facebookexternalhit", "whatsapp", "telegrambot", "lighthouse",
                "uptimerobot", "headlesschrome")) {
            if (ua.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private String buildDetailJsonLd(Discount d, String metaDesc, String canonical) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"@context\":\"https://schema.org\",\"@graph\":[");
        // BreadcrumbList
        sb.append("{\"@type\":\"BreadcrumbList\",\"itemListElement\":[");
        sb.append("{\"@type\":\"ListItem\",\"position\":1,\"name\":\"首頁\",\"item\":\"")
                .append(escapeJsonForScript(siteBase() + "/")).append("\"}");
        int pos = 2;
        String catLabel = categoryLabel(d.getCategory());
        if (catLabel != null) {
            sb.append(",{\"@type\":\"ListItem\",\"position\":").append(pos++)
                    .append(",\"name\":\"").append(escapeJsonForScript(catLabel))
                    .append("\",\"item\":\"").append(escapeJsonForScript(siteBase() + "/" + d.getCategory())).append("\"}");
        }
        sb.append(",{\"@type\":\"ListItem\",\"position\":").append(pos)
                .append(",\"name\":\"").append(escapeJsonForScript(d.getTitle() == null ? "" : d.getTitle()))
                .append("\",\"item\":\"").append(escapeJsonForScript(canonical)).append("\"}");
        sb.append("]},");
        // Offer
        sb.append("{\"@type\":\"Offer\",\"name\":\"").append(escapeJsonForScript(d.getTitle() == null ? "" : d.getTitle()))
                .append("\",\"description\":\"").append(escapeJsonForScript(metaDesc == null ? "" : metaDesc))
                .append("\",\"url\":\"").append(escapeJsonForScript(canonical)).append("\"");
        if (d.getImageUrl() != null && !d.getImageUrl().isBlank()) {
            sb.append(",\"image\":\"").append(escapeJsonForScript(d.getImageUrl().trim())).append("\"");
        }
        String merchantDisplay = d.getMerchantDisplay();
        if (merchantDisplay != null && !merchantDisplay.isBlank()) {
            sb.append(",\"seller\":{\"@type\":\"Organization\",\"name\":\"")
                    .append(escapeJsonForScript(merchantDisplay)).append("\"}");
        }
        if (d.getEndDate() != null) {
            sb.append(",\"validThrough\":\"").append(d.getEndDate()).append("T23:59:59+08:00\"");
        }
        sb.append(",\"availability\":\"https://schema.org/")
                .append(d.isExpired() ? "Discontinued" : "InStock").append("\"}");
        sb.append("]}");
        return sb.toString();
    }

    private String buildHomepageJsonLd() {
        String home = escapeJsonForScript(siteBase() + "/");
        String logoUrl = escapeJsonForScript(siteBase() + "/icon-512.png");
        String searchTarget = escapeJsonForScript(siteBase() + "/search?keyword={search_term_string}");
        return "{\"@context\":\"https://schema.org\",\"@graph\":["
                + "{\"@type\":\"WebSite\",\"name\":\"JetsoBanana\",\"alternateName\":\"香港著數導航\",\"url\":\"" + home + "\","
                + "\"inLanguage\":\"zh-HK\","
                + "\"potentialAction\":{\"@type\":\"SearchAction\",\"target\":\"" + searchTarget + "\",\"query-input\":\"required name=search_term_string\"}},"
                + "{\"@type\":\"Organization\",\"name\":\"JetsoBanana\",\"url\":\"" + home + "\","
                + "\"logo\":{\"@type\":\"ImageObject\",\"url\":\"" + logoUrl + "\",\"width\":512,\"height\":512}}"
                + "]}";
    }

    private String buildGuideJsonLd(String title, String description, String canonical) {
        String home = escapeJsonForScript(siteBase() + "/");
        String logoUrl = escapeJsonForScript(siteBase() + "/icon-512.png");
        String guidesUrl = escapeJsonForScript(siteBase() + "/guides");
        String escTitle = escapeJsonForScript(title);
        String escDesc = escapeJsonForScript(description);
        String escUrl = escapeJsonForScript(canonical);
        return "{\"@context\":\"https://schema.org\",\"@graph\":["
                + "{\"@type\":\"BreadcrumbList\",\"itemListElement\":["
                + "{\"@type\":\"ListItem\",\"position\":1,\"name\":\"首頁\",\"item\":\"" + home + "\"},"
                + "{\"@type\":\"ListItem\",\"position\":2,\"name\":\"著數攻略\",\"item\":\"" + guidesUrl + "\"},"
                + "{\"@type\":\"ListItem\",\"position\":3,\"name\":\"" + escTitle + "\",\"item\":\"" + escUrl + "\"}"
                + "]},"
                + "{\"@type\":\"Article\",\"headline\":\"" + escTitle + "\",\"description\":\"" + escDesc + "\","
                + "\"inLanguage\":\"zh-HK\",\"mainEntityOfPage\":\"" + escUrl + "\","
                + "\"author\":{\"@type\":\"Organization\",\"name\":\"JetsoBanana\"},"
                + "\"publisher\":{\"@type\":\"Organization\",\"name\":\"JetsoBanana\",\"url\":\"" + home + "\","
                + "\"logo\":{\"@type\":\"ImageObject\",\"url\":\"" + logoUrl + "\",\"width\":512,\"height\":512}}}"
                + "]}";
    }

    private static String categoryLabel(String category) {
        if (category == null) {
            return null;
        }
        return switch (category) {
            case "supermarket" -> "超市";
            case "dining" -> "飲食";
            case "warehouse" -> "家品開倉";
            case "others" -> "其他著數";
            default -> null;
        };
    }

    private static String escapeJsonForScript(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '<' -> sb.append("\\u003c");
                case '>' -> sb.append("\\u003e");
                case '&' -> sb.append("\\u0026");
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

    // ==========================================
    // 🛡️ CMS 後台保安系統 (JWT + BCrypt + Cookie 加固)
    // ==========================================
    @GetMapping("/daybuy-hq/login")
    public String loginPage(@RequestParam(required = false) String error, Model model) {
        if (error != null) {
            model.addAttribute("error", "登入失敗，請檢查帳號或密碼。");
        }
        return "login";
    }

    @PostMapping("/daybuy-hq/doLogin")
    public String doLogin(@RequestParam String username, @RequestParam String password,
                          HttpServletRequest request, HttpServletResponse response) {
        String ip = resolveClientIp(request);
        long now = System.currentTimeMillis();
        if (isLoginLocked(ip, now)) {
            log.warn("登入已鎖定（多次失敗），IP: {}", ip);
            return "redirect:/daybuy-hq/login?error=true";
        }
        boolean usernameMatches = JwtUtil.constantTimeEquals(adminUsername, username);
        boolean passwordMatches = passwordEncoder.matches(password == null ? "" : password, encodedAdminPassword);
        if (usernameMatches && passwordMatches) {
            synchronized (loginAttempts) {
                loginAttempts.remove(ip);
            }
            deletePersistedLoginAttempt(ip);
            String token = jwtUtil.generateToken(username);
            Cookie cookie = new Cookie("DAYBUY_ADMIN_TOKEN", token);
            cookie.setHttpOnly(true);
            cookie.setPath("/");
            cookie.setMaxAge(7 * 24 * 60 * 60);

            boolean isHttps = request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
            cookie.setSecure(isHttps);
            cookie.setAttribute("SameSite", "Lax");

            response.addCookie(cookie);
            return "redirect:/daybuy-hq";
        }
        if (recordLoginFailure(ip, System.currentTimeMillis())) {
            log.warn("登入多次失敗，已鎖定 IP 15 分鐘: {}", ip);
        }
        return "redirect:/daybuy-hq/login?error=true";
    }

    @PostMapping("/daybuy-hq/logout")
    public String logout(HttpServletRequest request, HttpServletResponse response) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if ("DAYBUY_ADMIN_TOKEN".equals(c.getName())) {
                    jwtUtil.revokeToken(c.getValue());
                    break;
                }
            }
        }
        boolean isHttps = request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
        org.springframework.http.ResponseCookie cleared = org.springframework.http.ResponseCookie.from("DAYBUY_ADMIN_TOKEN", "")
                .httpOnly(true)
                .secure(isHttps)
                .path("/")
                .maxAge(0)
                .sameSite("Lax")
                .build();
        response.addHeader(org.springframework.http.HttpHeaders.SET_COOKIE, cleared.toString());
        return "redirect:/daybuy-hq/login";
    }

    // ==========================================
    // 🚀 CMS 後台操作 (支援 Cloudinary 上載、編輯、刪除與 XSS 消毒)
    // ==========================================
    private static final int ADMIN_PAGE_SIZE = 50;

    private void populateAdminListModel(Model model, String rawFilter, String rawQ, int page) {
        String filter = rawFilter == null ? "all" : rawFilter.trim().toLowerCase(Locale.ROOT);
        if (!List.of("all", "active", "pending", "expired", "noimg").contains(filter)) {
            filter = "all";
        }
        String q = rawQ == null ? "" : rawQ.trim();
        String qLower = q.toLowerCase(Locale.ROOT);
        String qDigits = qLower.startsWith("#") ? qLower.substring(1) : qLower;

        List<Discount> all = discountRepository.findAllByOrderByIdDesc();
        int expiredCount = 0;
        int noImgCount = 0;
        List<Discount> filtered = new ArrayList<>();
        for (Discount d : all) {
            boolean isExpired = d.isExpired();
            boolean isPending = "PENDING".equals(d.getStatus());
            boolean isNoImg = d.getImageUrl() == null || d.getImageUrl().isBlank();
            if (isExpired) {
                expiredCount++;
            }
            if (isNoImg) {
                noImgCount++;
            }
            boolean match = switch (filter) {
                case "active" -> !isExpired && d.isPublished();
                case "pending" -> isPending;
                case "expired" -> isExpired;
                case "noimg" -> isNoImg;
                default -> true;
            };
            if (match && !qLower.isEmpty()) {
                String idStr = d.getId() != null ? String.valueOf(d.getId()) : "";
                String titleL = d.getTitle() == null ? "" : d.getTitle().toLowerCase(Locale.ROOT);
                String merchL = d.getMerchantDisplay() == null ? "" : d.getMerchantDisplay().toLowerCase(Locale.ROOT);
                String periodL = d.getPromoPeriod() == null ? "" : d.getPromoPeriod().toLowerCase(Locale.ROOT);
                match = idStr.equals(qDigits)
                        || titleL.contains(qLower)
                        || merchL.contains(qLower)
                        || periodL.contains(qLower);
            }
            if (match) {
                filtered.add(d);
            }
        }
        int totalPages = Math.max(1, (filtered.size() + ADMIN_PAGE_SIZE - 1) / ADMIN_PAGE_SIZE);
        int safePage = Math.max(0, Math.min(page, totalPages - 1));
        int from = safePage * ADMIN_PAGE_SIZE;
        int to = Math.min(from + ADMIN_PAGE_SIZE, filtered.size());

        model.addAttribute("discounts", filtered.subList(from, to));
        model.addAttribute("totalCount", all.size());
        model.addAttribute("filteredCount", filtered.size());
        model.addAttribute("expiredCount", expiredCount);
        model.addAttribute("noImgCount", noImgCount);
        model.addAttribute("pendingCount", discountRepository.countByStatus("PENDING"));
        model.addAttribute("messageCount", contactMessageRepository.count());
        model.addAttribute("feedbackCount", reviewFeedbackRepository.countByResolvedFalse());
        model.addAttribute("activePublishedCount", discountRepository.countActivePublished());
        model.addAttribute("currentFilter", filter);
        model.addAttribute("searchQ", q);
        model.addAttribute("currentPage", safePage);
        model.addAttribute("totalPages", totalPages);
        model.addAttribute("alertEnabled", errorAlertService.isEnabled());
        MerchantCoverageService.CoverageReport coverage = merchantCoverageService.analyze(all);
        model.addAttribute("missingTier1", coverage.missingTier1());
        model.addAttribute("overrepresentedMerchants", coverage.overrepresented());
        model.addAttribute("configuredAffiliateCount", affiliateService.countConfigured());
        model.addAttribute("totalAffiliateClicks", affiliateService.totalClicks());
    }

    @GetMapping("/daybuy-hq")
    public String adminPage(@RequestParam(defaultValue = "all") String filter,
                            @RequestParam(defaultValue = "") String q,
                            @RequestParam(defaultValue = "0") int page,
                            Model model) {
        model.addAttribute("discount", new Discount());
        populateAdminListModel(model, filter, q, page);
        return "admin";
    }

    @GetMapping("/daybuy-hq/messages")
    public String messagesPage(Model model) {
        model.addAttribute("messages", contactMessageRepository.findAllByOrderByCreatedAtDesc());
        return "messages";
    }

    @PostMapping("/daybuy-hq/messages/delete/{id}")
    public String deleteMessage(@PathVariable Long id) {
        contactMessageRepository.deleteById(id);
        return "redirect:/daybuy-hq/messages";
    }

    // ==========================================
    // 🤝 AI 共用回饋板（入貨 AI 每輪開工前讀取）
    // ==========================================
    @GetMapping("/daybuy-hq/feedback")
    public String feedbackPage(Model model) {
        model.addAttribute("activeFeedbacks", reviewFeedbackRepository.findByResolvedFalseOrderByIdDesc());
        model.addAttribute("allFeedbacks", reviewFeedbackRepository.findAllByOrderByResolvedAscIdDesc());
        return "feedback";
    }

    @PostMapping("/daybuy-hq/feedback/add")
    public String addFeedbackFromUi(@RequestParam(defaultValue = "RULE") String severity,
                                    @RequestParam(required = false) String merchant,
                                    @RequestParam(required = false) Long dealId,
                                    @RequestParam String message) {
        String cleanMsg = trimToNull(message, 2000);
        if (cleanMsg != null) {
            String sev = List.of("RULE", "FIX", "INFO").contains(severity.toUpperCase(Locale.ROOT))
                    ? severity.toUpperCase(Locale.ROOT)
                    : "RULE";
            ReviewFeedback fb = new ReviewFeedback();
            fb.setSeverity(sev);
            fb.setMerchant(trimToNull(merchant, 100));
            fb.setDealId(dealId);
            fb.setMessage(cleanMsg);
            fb.setResolved(false);
            reviewFeedbackRepository.save(fb);
        }
        return "redirect:/daybuy-hq/feedback";
    }

    @PostMapping("/daybuy-hq/feedback/resolve/{id}")
    public String resolveFeedbackFromUi(@PathVariable Long id) {
        reviewFeedbackRepository.findById(id).ifPresent(fb -> {
            fb.setResolved(true);
            reviewFeedbackRepository.save(fb);
        });
        return "redirect:/daybuy-hq/feedback";
    }

    @PostMapping("/daybuy-hq/feedback/delete/{id}")
    public String deleteFeedbackFromUi(@PathVariable Long id) {
        reviewFeedbackRepository.deleteById(id);
        return "redirect:/daybuy-hq/feedback";
    }

    // ==========================================
    // 🤖 自動入貨待審清單 (PENDING 草稿：批准先出街)
    // ==========================================
    @GetMapping("/daybuy-hq/review")
    public String reviewPage(Model model) {
        model.addAttribute("pendingDiscounts", discountRepository.findByStatusOrderByScrapedAtDesc("PENDING"));
        return "review";
    }

    @PostMapping("/daybuy-hq/review/approve/{id}")
    public String approveDiscount(@PathVariable Long id) {
        Discount d = discountRepository.findById(id).orElse(null);
        if (d != null) {
            // 🖼️ 斷尾：批准出街之前，先將未轉存嘅外部圖（例如 fbcdn）轉入 Cloudinary；
            // 轉唔到嘅圖會保留原網址，唔會阻住批准。
            int moved = imageRehostService.rehostDiscount(d);
            if (moved > 0) {
                log.info("批准 ID {} 前轉存咗 {} 張圖入 Cloudinary", id, moved);
            }
            // 🛡️ 批准時都行一次描述清洗：唔經新增／編輯表單入庫嘅內容（例如 ingest）都唔可以原樣上線
            d.setDescription(sanitizeDescription(d.getDescription()));
            d.setStatus("PUBLISHED");
            if (d.getEndDate() == null || d.getCreatedAt() == null) {
                d.setCreatedAt(LocalDateTime.now(Discount.HK_ZONE));
            }
            discountRepository.save(d);
        }
        return "redirect:/daybuy-hq/review";
    }

    @PostMapping("/daybuy-hq/review/reject/{id}")
    public String rejectDiscount(@PathVariable Long id) {
        Discount d = discountRepository.findById(id).orElse(null);
        discountRepository.deleteById(id);
        if (d != null) {
            cloudinaryService.deleteDiscountImagesAsync(List.of(d));
        }
        return "redirect:/daybuy-hq/review";
    }

    @GetMapping("/daybuy-hq/edit/{id}")
    public String editDiscountPage(@PathVariable Long id,
                                   @RequestParam(defaultValue = "all") String filter,
                                   @RequestParam(defaultValue = "") String q,
                                   @RequestParam(defaultValue = "0") int page,
                                   Model model) {
        Discount existingDiscount = discountRepository.findById(id).orElse(null);
        if (existingDiscount == null) {
            return "redirect:/daybuy-hq";
        }
        model.addAttribute("discount", existingDiscount);
        populateAdminListModel(model, filter, q, page);
        return "admin";
    }

    @PostMapping("/daybuy-hq/add")
    public String saveOrUpdateDiscount(
            @ModelAttribute Discount discount,
            @RequestParam(value = "coverImageFile", required = false) MultipartFile coverImageFile,
            @RequestParam(value = "extraImageFiles", required = false) MultipartFile[] extraImageFiles,
            RedirectAttributes redirectAttributes) {

        try {
            if (coverImageFile != null && !coverImageFile.isEmpty()) {
                String uploadedCoverUrl = cloudinaryService.uploadImage(coverImageFile);
                discount.setImageUrl(uploadedCoverUrl);
            }

            if (extraImageFiles != null && extraImageFiles.length > 0) {
                List<String> uploadedExtraUrls = new ArrayList<>();
                if (discount.getAdditionalImages() != null && !discount.getAdditionalImages().trim().isEmpty()) {
                    uploadedExtraUrls.add(discount.getAdditionalImages().trim());
                }
                for (MultipartFile file : extraImageFiles) {
                    if (file != null && !file.isEmpty()) {
                        uploadedExtraUrls.add(cloudinaryService.uploadImage(file));
                    }
                }
                discount.setAdditionalImages(String.join("\n", uploadedExtraUrls));
            }
        } catch (Exception e) {
            // ⚠️ 2026-10-23 修復：Cloudinary 從未設定過帳號 (Render 環境冇 cloudinary 變數，
            // 一直用緊程式嘅 placeholder 值)，上載必然失敗；之前 catch 完照 throw 500，
            // 搞到成條優惠入唔到 (2026-10-23 後台入 OSAMU GOODS 優惠實測中招)。
            // 改為：上載失敗只記低，保留表單填嘅圖片網址繼續存檔，唔好成單死火。
            // (封面若已上載成功先失敗，imageUrl 已 set 好；附加圖未完成就保留原值。)
            log.warn("Cloudinary 圖片上載失敗，改用表單圖片網址存檔: {}", e.getMessage());
            errorAlertService.notifyError("cloudinary-upload", "Cloudinary 圖片上載失敗: " + e.getMessage());
        }

        // 🖼️ 斷尾：檔案上載完之後，將表單網址欄入面嘅外部圖（例如 fbcdn）
        // 即時轉存入 Cloudinary；已經係 Cloudinary 嘅圖會跳過，轉唔到嘅保留原網址。
        // 咁之後無論人手定排程入嘅草稿，一出世就已經係永久圖，唔使事後逐批轉。
        imageRehostService.rehostDiscount(discount);

        // 🛡️ 只接受 http／https 圖片同來源連結，擋 javascript: 及非圖片 Facebook 網頁連結（如 facebook.com/photo/ 或 /reel/）
        List<String> warnings = new ArrayList<>();
        String rawCover = discount.getImageUrl();
        String cleanCover = onlyImageUrl(rawCover);
        if (rawCover != null && !rawCover.isBlank() && cleanCover == null) {
            warnings.add("封面網址非直接圖片連結（例如 Facebook 帖文／Reel 網頁），已自動清除，請直接上載圖片。");
        }
        discount.setImageUrl(cleanCover);
        discount.setSourceUrl(onlyHttpUrl(discount.getSourceUrl()));
        if (discount.getAdditionalImages() != null && !discount.getAdditionalImages().isBlank()) {
            List<String> keptUrls = new ArrayList<>();
            int droppedExtras = 0;
            for (String line : discount.getAdditionalImages().split("\n")) {
                if (line.isBlank()) {
                    continue;
                }
                String keptUrl = onlyImageUrl(line);
                if (keptUrl != null) {
                    keptUrls.add(keptUrl);
                } else {
                    droppedExtras++;
                }
            }
            if (droppedExtras > 0) {
                warnings.add("額外圖片中有 " + droppedExtras + " 條非直接圖片連結，已自動忽略。");
            }
            discount.setAdditionalImages(String.join("\n", keptUrls));
        }

        // 📅 若未填結束日期，嘗試從優惠期文字自動抽取（抽唔到則維持留空）
        if (discount.getEndDate() == null && discount.getPromoPeriod() != null && !discount.getPromoPeriod().isBlank()) {
            DateExtractor.Result extracted = DateExtractor.extract(discount.getPromoPeriod());
            if (extracted.endDate != null) {
                discount.setEndDate(extracted.endDate);
            }
        }

        discount.setDescription(sanitizeDescription(discount.getDescription()));

        // 🏪 商戶名正規化：JHC / 百佳 PARKnSHOP 等寫法入庫即轉做 canonical 名，唔好再分裂商戶頁
        discount.setMerchant(MerchantNames.canonical(trimToNull(discount.getMerchant(), 255)));
        discount.setSourceName(trimToNull(discount.getSourceName(), 255));

        if (discount.getId() != null) {
            Discount existing = discountRepository.findById(discount.getId()).orElse(null);
            if (existing != null) {
                discount.setViewCount(existing.getViewCount());
                // 🤖 表單冇嘅欄位要保留原值，唔好俾編輯一次就洗走入貨來源資料/狀態
                if (discount.getStatus() == null) {
                    discount.setStatus(existing.getStatus());
                }
                // 來源名稱/連結而家後台表單有得改，唔好再用舊值覆蓋；去重鍵同抓取時間冇表單欄位，繼續保留原值
                discount.setSourceKey(existing.getSourceKey());
                discount.setScrapedAt(existing.getScrapedAt());
                boolean republishingDateless = "PENDING".equals(existing.getStatus())
                        && "PUBLISHED".equals(discount.getStatus())
                        && discount.getEndDate() == null;
                if (republishingDateless || existing.getCreatedAt() == null) {
                    discount.setCreatedAt(LocalDateTime.now(Discount.HK_ZONE));
                } else {
                    discount.setCreatedAt(existing.getCreatedAt());
                }
            }
        }
        if (discount.getStatus() == null) {
            discount.setStatus("PUBLISHED");
        }

        // ⚠️ 儲存品質提醒（唔阻斷存檔，提醒管理員補圖／去重／補商戶）
        if (discount.getImageUrl() == null || discount.getImageUrl().isBlank()) {
            warnings.add("此優惠目前未有封面圖（前台／後台將顯示黃色商戶名框）。");
        }
        boolean hasFbcdn = (discount.getImageUrl() != null && discount.getImageUrl().contains("fbcdn.net"))
                || (discount.getAdditionalImages() != null && discount.getAdditionalImages().contains("fbcdn.net"));
        if (hasFbcdn) {
            warnings.add("此優惠仍有 fbcdn.net 圖片連結（轉存 Cloudinary 未成功），日後可能過期失效。");
        }
        if (discount.getMerchant() == null || discount.getMerchant().isBlank()) {
            warnings.add("商戶欄留空，建議補上以便正確歸類商戶專頁。");
        }
        if (discount.getTitle() != null && !discount.getTitle().isBlank()) {
            String normalizedTitle = discount.getTitle().trim().replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
            for (Discount other : discountRepository.findAllPublished()) {
                if (discount.getId() != null && discount.getId().equals(other.getId())) {
                    continue;
                }
                if (other.getTitle() != null
                        && other.getTitle().trim().replaceAll("\\s+", "").toLowerCase(Locale.ROOT).equals(normalizedTitle)) {
                    warnings.add("偵測到與現有公開優惠 #" + other.getId() + " 標題重複，請確認是否需要合併或刪除。");
                    break;
                }
            }
        }

        Discount saved = discountRepository.save(discount);
        if ("PENDING".equals(saved.getStatus())) {
            autoReviewTriggerService.scheduleTrigger();
        }
        if (!warnings.isEmpty()) {
            redirectAttributes.addFlashAttribute("saveWarnings", warnings);
        }
        return "redirect:/daybuy-hq"; 
    }

    // 🛡️ 描述清洗 choke point：新增／編輯／批准全部行同一套清洗，移除內部發佈標記並經 Jsoup 消毒
    private String sanitizeDescription(String html) {
        if (html == null) {
            return null;
        }
        String stripped = DescriptionCleaner.stripInternalMarkers(html);
        Safelist customSafelist = Safelist.relaxed().addAttributes(":all", "class");
        return Jsoup.clean(stripped, customSafelist);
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

    // 🛡️ 只接受 http／https，否則返 null（擋 javascript: 等危險 scheme）
    private String onlyHttpUrl(String url) {
        if (url == null) {
            return null;
        }
        String u = url.trim();
        if (u.isEmpty()) {
            return null;
        }
        if (u.startsWith("http://") || u.startsWith("https://")) {
            return u;
        }
        return null;
    }

    // 🛡️ 圖片網址額外擋走 Facebook 網頁／Reel 連結（佢哋係 HTML 頁唔係圖片檔，貼落 <img> 必爛圖）
    private String onlyImageUrl(String url) {
        String u = onlyHttpUrl(url);
        if (u == null) {
            return null;
        }
        String lower = u.toLowerCase(Locale.ROOT);
        if (lower.contains("://www.facebook.com/photo")
                || lower.contains("://facebook.com/photo")
                || lower.contains("://m.facebook.com/photo")
                || lower.contains("://www.facebook.com/reel")
                || lower.contains("://facebook.com/reel")
                || lower.contains("://m.facebook.com/reel")) {
            return null;
        }
        return u;
    }

    // 🖼️ 一鍵遷移：將所有已存優惠入面仲係外部網址嘅圖一次過轉入 Cloudinary。
    // 已經係 Cloudinary 嘅圖會跳過；轉唔到嘅保留原網址。只改圖片網址，唔改其他欄位。
    // （後台管理員先入到嚟，/daybuy-hq/** 本身已經受管理員登入保護。）
    @PostMapping("/daybuy-hq/rehost-all-images")
    public String rehostAllImages() {
        int deals = 0;
        int images = 0;
        for (Discount d : discountRepository.findAll()) {
            int moved = imageRehostService.rehostDiscount(d);
            if (moved > 0) {
                discountRepository.save(d);
                deals++;
                images += moved;
            }
        }
        log.info("一鍵轉圖完成：轉咗 {} 張優惠、{} 張圖入 Cloudinary", deals, images);
        return "redirect:/daybuy-hq?rehosted=" + deals + "&rehostedImages=" + images;
    }

    @PostMapping("/daybuy-hq/delete-expired")
    public String deleteExpiredDiscounts() {
        List<Discount> expired = cloudinaryService.isConfigured() ? discountRepository.findExpired() : List.of();
        int deleted = discountRepository.deleteExpired();
        if (!expired.isEmpty()) {
            cloudinaryService.deleteDiscountImagesAsync(expired);
        }
        log.info("一鍵清理已過期優惠：共刪除 {} 筆", deleted);
        return "redirect:/daybuy-hq?deletedExpired=" + deleted;
    }

    @PostMapping("/daybuy-hq/test-alert")
    public String testAlertWebhook() {
        if (!errorAlertService.isEnabled()) {
            return "redirect:/daybuy-hq?alertTested=disabled";
        }
        errorAlertService.notifyError("manual-test-" + System.currentTimeMillis(), "後台手動測試：Webhook 連線正常！");
        return "redirect:/daybuy-hq?alertTested=ok";
    }

    @PostMapping("/daybuy-hq/delete/{id}")
    public String deleteDiscount(@PathVariable Long id) {
        Discount d = discountRepository.findById(id).orElse(null);
        discountRepository.deleteById(id);
        if (d != null) {
            cloudinaryService.deleteDiscountImagesAsync(List.of(d));
        }
        return "redirect:/daybuy-hq"; 
    }

}