package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.repository.ReviewFeedbackRepository;
import com.discount.discount_web.security.JwtUtil;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@TestPropertySource(properties = "daybuy.review.key=test-review-secret-123")
class ReviewApiTest {

    private static final String HEADER = "X-Review-Key";
    private static final String KEY = "test-review-secret-123";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private ReviewFeedbackRepository reviewFeedbackRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Value("${daybuy.admin.username}")
    private String adminUsername;

    private MockMvc mockMvc;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        discountRepository.deleteAll();
        reviewFeedbackRepository.deleteAll();
    }

    @Test
    void rejectsMissingOrInvalidReviewKey() throws Exception {
        mockMvc.perform(get("/api/review/queue"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/review/queue").header(HEADER, "wrong-key"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void queueListsPendingAndSinceIdPublishedDeals() throws Exception {
        Discount oldPub = new Discount();
        oldPub.setTitle("舊公開優惠");
        oldPub.setMerchant("惠康");
        oldPub.setCategory("supermarket");
        oldPub.setStatus("PUBLISHED");
        oldPub.setImageUrl("https://res.cloudinary.com/demo/image/upload/old.jpg");
        Discount savedOld = discountRepository.save(oldPub);

        Discount newPub = new Discount();
        newPub.setTitle("新公開優惠");
        newPub.setMerchant("百佳");
        newPub.setCategory("supermarket");
        newPub.setStatus("PUBLISHED");
        newPub.setImageUrl("https://res.cloudinary.com/demo/image/upload/new.jpg");
        Discount savedNew = discountRepository.save(newPub);

        Discount pending = new Discount();
        pending.setTitle("待審優惠");
        pending.setMerchant("萬寧");
        pending.setCategory("others");
        pending.setStatus("PENDING");
        pending.setImageUrl("https://res.cloudinary.com/demo/image/upload/pending.jpg");
        Discount savedPending = discountRepository.save(pending);

        mockMvc.perform(get("/api/review/queue")
                        .param("sinceId", String.valueOf(savedOld.getId()))
                        .header(HEADER, KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.total").value(3))
                .andExpect(jsonPath("$.counts.published").value(2))
                .andExpect(jsonPath("$.counts.pending").value(1))
                .andExpect(jsonPath("$.pending[0].id").value(savedPending.getId()))
                .andExpect(jsonPath("$.recentPublished.length()").value(1))
                .andExpect(jsonPath("$.recentPublished[0].id").value(savedNew.getId()));
    }

    @Test
    void updateApproveDeleteAndNotifyLifecycleWorks() throws Exception {
        Discount d = new Discount();
        d.setTitle("豐澤測試優惠");
        d.setMerchant("IKEA");
        d.setCategory("warehouse");
        d.setStatus("PENDING");
        d.setDescription("<p>原描述</p><script>alert(1)</script>");
        d.setImageUrl("https://res.cloudinary.com/demo/image/upload/sample.jpg");
        Discount saved = discountRepository.save(d);

        // Update with XSS attempt + merchant canonicalization + endDate
        String patchJson = """
                {
                  "merchant": "IKEA",
                  "description": "<p>Garmin Forerunner 165 $1,399</p><script>evil()</script>",
                  "endDate": "%s"
                }
                """.formatted(LocalDate.now().plusDays(7));

        mockMvc.perform(put("/api/review/" + saved.getId())
                        .header(HEADER, KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(patchJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(true))
                .andExpect(jsonPath("$.discount.merchant").value("宜家"))
                .andExpect(content().string(containsString("Garmin Forerunner 165")))
                .andExpect(content().string(not(containsString("<script>"))));

        // Invalid category rejected
        mockMvc.perform(put("/api/review/" + saved.getId())
                        .header(HEADER, KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"invalid\"}"))
                .andExpect(status().isBadRequest());

        // Approve publishes the pending draft
        mockMvc.perform(post("/api/review/" + saved.getId() + "/approve")
                        .header(HEADER, KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approved").value(true))
                .andExpect(jsonPath("$.discount.status").value("PUBLISHED"));

        Discount reloaded = discountRepository.findById(saved.getId()).orElseThrow();
        assertEquals("PUBLISHED", reloaded.getStatus());

        // Notify endpoint returns 200
        mockMvc.perform(post("/api/review/notify")
                        .header(HEADER, KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"審核完成：批准 1 筆\"}"))
                .andExpect(status().isOk());

        // Delete removes the record
        mockMvc.perform(delete("/api/review/" + saved.getId())
                        .header(HEADER, KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));

        assertFalse(discountRepository.existsById(saved.getId()));

        mockMvc.perform(delete("/api/review/" + saved.getId())
                        .header(HEADER, KEY))
                .andExpect(status().isNotFound());
    }

    @Test
    void sharedFeedbackApiAndAdminPageWorkWithKeyAndAdminCookie() throws Exception {
        // Anonymous request rejected
        mockMvc.perform(get("/api/review/feedback"))
                .andExpect(status().isUnauthorized());

        // Create feedback via X-Review-Key
        String createBody = """
                {
                  "severity": "FIX",
                  "merchant": "豐澤",
                  "dealId": 742,
                  "message": "型號必須逐字核對海報原圖，唔好憑記憶估型號。"
                }
                """;
        mockMvc.perform(post("/api/review/feedback")
                        .header(HEADER, KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(true))
                .andExpect(jsonPath("$.feedback.severity").value("FIX"))
                .andExpect(jsonPath("$.feedback.merchant").value("豐澤"));

        Long fbId = reviewFeedbackRepository.findByResolvedFalseOrderByIdDesc().get(0).getId();

        // Readable by X-Review-Key
        mockMvc.perform(get("/api/review/feedback").header(HEADER, KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeCount").value(1))
                .andExpect(jsonPath("$.items[0].id").value(fbId));

        // Also readable by logged-in admin cookie (for ingestor AI browser session)
        Cookie adminCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken(adminUsername));
        mockMvc.perform(get("/api/review/feedback").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeCount").value(1));

        // Admin HTML view renders feedback and excludes analytics/adsense
        mockMvc.perform(get("/daybuy-hq/feedback").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("型號必須逐字核對海報原圖")))
                .andExpect(content().string(not(containsString("adsbygoogle.js"))))
                .andExpect(content().string(not(containsString("googletagmanager.com"))));

        // Resolve hides from active list, still visible with includeResolved=true
        mockMvc.perform(post("/api/review/feedback/" + fbId + "/resolve").header(HEADER, KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolved").value(true));

        mockMvc.perform(get("/api/review/feedback").header(HEADER, KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeCount").value(0))
                .andExpect(jsonPath("$.items.length()").value(0));

        mockMvc.perform(get("/api/review/feedback").param("includeResolved", "true").header(HEADER, KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));

        // Delete removes completely
        mockMvc.perform(delete("/api/review/feedback/" + fbId).header(HEADER, KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));
    }
}
