package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.AffiliateClickStatRepository;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.security.JwtUtil;
import com.discount.discount_web.service.AffiliateService;
import com.discount.discount_web.service.AutoReviewTriggerService;
import com.discount.discount_web.service.MerchantCoverageService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@TestPropertySource(properties = {
        "daybuy.review.key=test-review-key",
        "daybuy.affiliate.moneyhero-url=https://www.moneyhero.com.hk/zh/credit-card/all?ref=jetsobanana",
        "daybuy.affiliate.fortress-url=https://www.fortress.com.hk/zt/?ref=jetsobanana"
})
class MerchantCoverageAndAffiliateTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private AffiliateClickStatRepository affiliateClickStatRepository;

    @Autowired
    private MerchantCoverageService merchantCoverageService;

    @Autowired
    private AffiliateService affiliateService;

    @Autowired
    private JwtUtil jwtUtil;

    private MockMvc mockMvc;
    private Cookie adminCookie;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        adminCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken("testadmin"));
        discountRepository.deleteAll();
        affiliateClickStatRepository.deleteAll();
    }

    @Test
    void merchantCoverageDetectsMissingTier1AndOverrepresentedQuota() throws Exception {
        for (int i = 1; i <= 26; i++) {
            Discount d = new Discount();
            d.setTitle("豐澤家電優惠 #" + i);
            d.setMerchant("豐澤");
            d.setCategory("others");
            d.setStatus("PUBLISHED");
            discountRepository.save(d);
        }
        Discount mcd = new Discount();
        mcd.setTitle("麥當勞套餐");
        mcd.setMerchant("麥當勞");
        mcd.setCategory("dining");
        mcd.setStatus("PUBLISHED");
        discountRepository.save(mcd);

        MerchantCoverageService.CoverageReport report =
                merchantCoverageService.analyze(discountRepository.findAllPublished());

        assertTrue(report.missingTier1().contains("7-Eleven"));
        assertTrue(report.missingTier1().contains("萬寧"));
        assertFalse(report.missingTier1().contains("麥當勞"));
        assertEquals(1, report.overrepresented().size());
        assertEquals("豐澤", report.overrepresented().get(0).merchant());

        mockMvc.perform(get("/api/review/health").header("X-Review-Key", "test-review-key"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"7-Eleven\"")))
                .andExpect(content().string(containsString("\"affiliatesConfigured\":2")));

        mockMvc.perform(get("/daybuy-hq").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("缺貨第一梯隊：")))
                .andExpect(content().string(containsString("佔比偏高：")))
                .andExpect(content().string(containsString("聯盟夥伴 <strong>2</strong>/8")));
    }

    @Test
    void affiliateRedirectTracksHumanClicksBlocksBotsRejectsUnconfiguredAndRendersContextualSlots() throws Exception {
        assertEquals("", AffiliateService.sanitizeHttpsUrl("http://insecure.example.com"));
        assertEquals("", AffiliateService.sanitizeHttpsUrl("javascript:alert(1)"));
        assertEquals("https://example.com/aff", AffiliateService.sanitizeHttpsUrl(" https://example.com/aff "));

        // Configured slug redirects cleanly with noindex + increments DB clicks
        mockMvc.perform(get("/go/moneyhero").header("User-Agent", "Mozilla/5.0 Chrome/120"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://www.moneyhero.com.hk/zh/credit-card/all?ref=jetsobanana"))
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"));
        assertEquals(1L, affiliateService.totalClicks());

        // Bot user-agent redirects without inflating click count
        mockMvc.perform(get("/go/moneyhero").header("User-Agent", "Googlebot/2.1"))
                .andExpect(status().isFound());
        assertEquals(1L, affiliateService.totalClicks());

        // Unconfigured or unknown slug returns 404 (no open redirect)
        mockMvc.perform(get("/go/foodpanda")).andExpect(status().isNotFound());
        mockMvc.perform(get("/go/unknown-partner")).andExpect(status().isNotFound());

        // Guide page renders MoneyHero affiliate card cleanly
        mockMvc.perform(get("/guides/credit-card-rebate"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/go/moneyhero\"")))
                .andExpect(content().string(containsString("rel=\"sponsored noopener noreferrer\"")));

        // Guide without configured affiliate hides box cleanly
        mockMvc.perform(get("/guides/yuu-stamps"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("jb-affiliate-box"))));

        // Merchant page & detail page for Fortress show Fortress affiliate CTA
        Discount f = new Discount();
        f.setTitle("豐澤限時激減");
        f.setMerchant("豐澤");
        f.setCategory("others");
        f.setStatus("PUBLISHED");
        Long fid = discountRepository.save(f).getId();

        mockMvc.perform(get("/merchant/豐澤"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/go/fortress\"")));

        mockMvc.perform(get("/discount/" + fid))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/go/fortress\"")))
                .andExpect(content().string(containsString("免登入睇最新價")));
    }

    @Test
    void autoReviewTriggerDisabledWithoutTokenAndBuildsValidDispatchUrlWhenConfigured() {
        AutoReviewTriggerService disabled = new AutoReviewTriggerService("", "owner/repo", "auto-review.yml", "main", 180);
        try {
            assertFalse(disabled.isEnabled());
            assertFalse(disabled.scheduleTrigger());
        } finally {
            disabled.shutdown();
        }

        AutoReviewTriggerService enabled = new AutoReviewTriggerService("ghp_dummy", "kk36181888-cell/hk-discount-web", "auto-review.yml", "main", 180);
        try {
            assertTrue(enabled.isEnabled());
            assertEquals(
                    "https://api.github.com/repos/kk36181888-cell/hk-discount-web/actions/workflows/auto-review.yml/dispatches",
                    enabled.buildDispatchUrl());
        } finally {
            enabled.shutdown();
        }
    }
}
