package com.discount.discount_web;

import com.discount.discount_web.model.ContactMessage;
import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.ContactMessageRepository;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.security.JwtUtil;
import com.discount.discount_web.service.CloudinaryService;
import com.discount.discount_web.service.DateExtractor;
import com.discount.discount_web.service.MerchantNames;
import com.discount.discount_web.service.SearchService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class AuditFixesTest {

    private static final Pattern CSRF_INPUT = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private ContactMessageRepository contactMessageRepository;

    @Autowired
    private SearchService searchService;

    @Autowired
    private JwtUtil jwtUtil;

    private MockMvc mockMvc;
    private Cookie adminCookie;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        adminCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken("testadmin"));
        discountRepository.deleteAll();
        contactMessageRepository.deleteAll();
    }

    private String extractCsrf(String html) {
        Matcher m = CSRF_INPUT.matcher(html);
        assertTrue(m.find(), "Expected _csrf hidden input in rendered HTML");
        return m.group(1);
    }

    @Test
    void publishedDetailSanitizesRawDbHtmlIncludesJsonLdAndSkipsBotViews() throws Exception {
        Discount d = new Discount();
        d.setTitle("麥當勞安全測試");
        d.setMerchant("麥當勞");
        d.setCategory("dining");
        d.setStatus("PUBLISHED");
        d.setEndDate(Discount.todayHk().plusDays(5));
        d.setImageUrl("https://res.cloudinary.com/demo/image/upload/v123/daybuy_discounts/burger.png");
        d.setDescription("<p>安全文字</p><script>alert('xss')</script><img src=x onerror=alert(1)>");
        Long id = discountRepository.save(d).getId();

        // Bot request must NOT increment viewCount, must sanitize XSS, must include JSON-LD and optimized Cloudinary URL
        mockMvc.perform(get("/discount/" + id).header("User-Agent", "Googlebot/2.1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Permissions-Policy", containsString("geolocation=()")))
                .andExpect(content().string(containsString("安全文字")))
                .andExpect(content().string(not(containsString("alert('xss')"))))
                .andExpect(content().string(not(containsString("onerror="))))
                .andExpect(content().string(containsString("application/ld+json")))
                .andExpect(content().string(containsString("f_auto,q_auto,w_1200,c_limit")))
                .andExpect(content().string(not(containsString("noindex"))));
        assertEquals(0, discountRepository.findById(id).orElseThrow().getViewCount());

        // Human browser increments viewCount
        mockMvc.perform(get("/discount/" + id).header("User-Agent", "Mozilla/5.0"))
                .andExpect(status().isOk());
        assertEquals(1, discountRepository.findById(id).orElseThrow().getViewCount());
    }

    @Test
    void expiredDetailHasNoindexMeta() throws Exception {
        Discount d = new Discount();
        d.setTitle("已過期詳情頁測試");
        d.setStatus("PUBLISHED");
        d.setEndDate(Discount.todayHk().minusDays(2));
        Long id = discountRepository.save(d).getId();

        mockMvc.perform(get("/discount/" + id))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("content=\"noindex, follow\"")));
    }

    @Test
    void searchSupportsMultiKeywordAndHkMerchantAliases() {
        Discount d = new Discount();
        d.setTitle("麥當勞 安格斯牛肉漢堡套餐");
        d.setMerchant("麥當勞");
        d.setCategory("dining");
        d.setStatus("PUBLISHED");
        discountRepository.save(d);

        Discount d2 = new Discount();
        d2.setTitle("OK便利店 關東煮");
        d2.setMerchant("Circle K");
        d2.setCategory("supermarket");
        d2.setStatus("PUBLISHED");
        discountRepository.save(d2);

        assertEquals(1, searchService.search("麥當勞 漢堡", "latest", PageRequest.of(0, 20)).getTotalElements());
        assertEquals(1, searchService.search("M記 安格斯", "latest", PageRequest.of(0, 20)).getTotalElements());
        assertEquals(0, searchService.search("麥當勞 關東煮", "latest", PageRequest.of(0, 20)).getTotalElements());
        assertEquals(1, searchService.search("Circle K", "latest", PageRequest.of(0, 20)).getTotalElements());
        assertEquals("OK便利店", MerchantNames.canonical("Circle K"));
        assertEquals("百佳", MerchantNames.canonical("香港百佳超級市場"));
    }

    @Test
    void cloudinaryHelpersOptimizeAndExtractPublicId() {
        String raw = "https://res.cloudinary.com/demo/image/upload/v1797616159/daybuy_discounts/abc123.png";
        String opt = Discount.optimizeCloudinaryUrl(raw, "f_auto,q_auto,w_600,c_limit");
        assertEquals("https://res.cloudinary.com/demo/image/upload/f_auto,q_auto,w_600,c_limit/v1797616159/daybuy_discounts/abc123.png", opt);
        assertEquals(opt, Discount.optimizeCloudinaryUrl(opt, "f_auto,q_auto,w_600,c_limit"));
        assertEquals("https://example.com/a.jpg", Discount.optimizeCloudinaryUrl("https://example.com/a.jpg", "f_auto"));

        assertEquals("daybuy_discounts/abc123", CloudinaryService.extractPublicId(raw));
        assertEquals("daybuy_discounts/abc123", CloudinaryService.extractPublicId(opt));
        assertNull(CloudinaryService.extractPublicId("https://example.com/a.jpg"));
    }

    @Test
    void dateExtractorSupportsExtendedFormats() {
        DateExtractor.Result multiUntil = DateExtractor.extract("優惠至2026年12月17日；NAJEL至2026年12月31日");
        assertEquals(LocalDate.of(2026, 12, 31), multiUntil.endDate);

        DateExtractor.Result monthLimited = DateExtractor.extract("11月限定優惠");
        assertNotNull(monthLimited.endDate);
        assertEquals(11, monthLimited.endDate.getMonthValue());
        assertEquals(30, monthLimited.endDate.getDayOfMonth());
    }

    @Test
    void contactSpamFilterDropsColdOutreachAndReviewMessagesHaveTwoStepDelete() throws Exception {
        MvcResult form = mockMvc.perform(get("/contact")).andExpect(status().isOk()).andReturn();
        String csrf = extractCsrf(form.getResponse().getContentAsString());
        MockHttpSession session = (MockHttpSession) form.getRequest().getSession(false);

        mockMvc.perform(post("/contact")
                        .session(session)
                        .param("_csrf", csrf)
                        .param("subject", "Instagram growth for jetsobanana.com")
                        .param("message", "Try instagrow free trial"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("多謝你嘅留言")));
        assertEquals(0, contactMessageRepository.count());

        ContactMessage legit = new ContactMessage();
        legit.setSubject("合法報料");
        legit.setMessage("百佳有新優惠");
        contactMessageRepository.save(legit);

        mockMvc.perform(get("/daybuy-hq/messages").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-two-step-delete")));

        Discount pending = new Discount();
        pending.setTitle("待審防誤刪測試");
        pending.setStatus("PENDING");
        discountRepository.save(pending);

        mockMvc.perform(get("/daybuy-hq/review").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-two-step-delete")))
                .andExpect(content().string(containsString("預覽詳情")));
    }

    @Test
    void adminFilterSearchAndDeleteExpiredWork() throws Exception {
        Discount active = new Discount();
        active.setTitle("有效百佳優惠");
        active.setMerchant("百佳");
        active.setStatus("PUBLISHED");
        active.setEndDate(Discount.todayHk().plusDays(5));
        discountRepository.save(active);

        Discount expired = new Discount();
        expired.setTitle("舊已過期優惠");
        expired.setStatus("PUBLISHED");
        expired.setEndDate(Discount.todayHk().minusDays(3));
        discountRepository.save(expired);

        MvcResult admin = mockMvc.perform(get("/daybuy-hq").param("q", "百佳").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("有效百佳優惠")))
                .andExpect(content().string(not(containsString("舊已過期優惠"))))
                .andReturn();

        String csrf = extractCsrf(admin.getResponse().getContentAsString());
        MockHttpSession session = (MockHttpSession) admin.getRequest().getSession(false);

        mockMvc.perform(post("/daybuy-hq/delete-expired")
                        .cookie(adminCookie)
                        .session(session)
                        .param("_csrf", csrf))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/daybuy-hq?deletedExpired=1"));

        assertEquals(1, discountRepository.count());
    }
}
