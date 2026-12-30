package com.discount.discount_web;

import com.discount.discount_web.config.AnalyticsModelAdvice;
import com.discount.discount_web.controller.PageController;
import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.security.JwtUtil;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDateTime;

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
@TestPropertySource(properties = "daybuy.social.telegram-url=https://t.me/jetsobanana")
class UxSeoRetentionUpgradesTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Value("${daybuy.site.base-url}")
    private String baseUrl;

    private MockMvc mockMvc;
    private String base;

    @BeforeEach
    void setup() {
        base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        discountRepository.deleteAll();
    }

    @Test
    void bogoFilterExcludes85And75PercentOffWhileKeepingTrueBogoAndHalfPrice() {
        Discount eightyFiveOff = new Discount();
        eightyFiveOff.setTitle("大快活【指定套餐85折】");
        eightyFiveOff.setDescription("<p>全單低至85折，外賣自取額外75折或65折。</p>");
        assertFalse(PageController.isBogoOrHalfPrice(eightyFiveOff));

        Discount freebie = new Discount();
        freebie.setTitle("屈臣氏【買滿$300送贈品】");
        freebie.setDescription("<p>單一消費滿$300送收納袋一個。</p>");
        assertFalse(PageController.isBogoOrHalfPrice(freebie));

        Discount trueHalf = new Discount();
        trueHalf.setTitle("惠康【精選雪糕5折激減】");
        assertTrue(PageController.isBogoOrHalfPrice(trueHalf));

        Discount trueBogo = new Discount();
        trueBogo.setTitle("必勝客【外賣自取批買一送一】");
        assertTrue(PageController.isBogoOrHalfPrice(trueBogo));

        Discount trueSecondHalf = new Discount();
        trueSecondHalf.setTitle("萬寧【精選洗頭水第二件半價】");
        assertTrue(PageController.isBogoOrHalfPrice(trueSecondHalf));
    }

    @Test
    void homepageUsesCompactMobileGridEagerSpotlightOgSiteNameTelegramAndDatelessPill() throws Exception {
        Discount d = new Discount();
        d.setTitle("麥當勞【早餐限定套餐】");
        d.setMerchant("麥當勞");
        d.setCategory("dining");
        d.setStatus("PUBLISHED");
        d.setImageUrl("https://res.cloudinary.com/demo/image/upload/mcd.jpg");
        discountRepository.save(d);

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("property=\"og:site_name\" content=\"JetsoBanana\"")))
                .andExpect(content().string(containsString("loading=\"eager\"")))
                .andExpect(content().string(containsString("fetchpriority=\"high\"")))
                .andExpect(content().string(containsString("row-cols-2 row-cols-md-3")))
                .andExpect(content().string(containsString("期間限定")))
                .andExpect(content().string(containsString("https://t.me/jetsobanana")))
                .andExpect(content().string(containsString("aria-label=\"搜尋商戶或貨品\"")));
    }

    @Test
    void detailPagePrioritizesSameMerchantRelatedDealsAndHasBreadcrumbNavUpdatedDateAndBookmarks() throws Exception {
        Discount main = new Discount();
        main.setTitle("麥當勞【主優惠】");
        main.setMerchant("麥當勞");
        main.setCategory("dining");
        main.setStatus("PUBLISHED");
        main.setSourceUrl("https://www.mcdonalds.com.hk/");
        main.setCreatedAt(LocalDateTime.of(2026, 12, 30, 10, 0));
        Long mainId = discountRepository.save(main).getId();

        Discount sameMerchant = new Discount();
        sameMerchant.setTitle("麥當勞【同商戶推薦】");
        sameMerchant.setMerchant("麥當勞");
        sameMerchant.setCategory("dining");
        sameMerchant.setStatus("PUBLISHED");
        discountRepository.save(sameMerchant);

        Discount sameCategory = new Discount();
        sameCategory.setTitle("KFC【同分類推薦】");
        sameCategory.setMerchant("KFC");
        sameCategory.setCategory("dining");
        sameCategory.setStatus("PUBLISHED");
        discountRepository.save(sameCategory);

        Discount otherCategory = new Discount();
        otherCategory.setTitle("豐澤【完全唔同分類電器】");
        otherCategory.setMerchant("豐澤");
        otherCategory.setCategory("others");
        otherCategory.setStatus("PUBLISHED");
        discountRepository.save(otherCategory);

        Discount sameMerchant2 = new Discount();
        sameMerchant2.setTitle("麥當勞【同商戶第二推薦】");
        sameMerchant2.setMerchant("麥當勞");
        sameMerchant2.setCategory("dining");
        sameMerchant2.setStatus("PUBLISHED");
        discountRepository.save(sameMerchant2);

        mockMvc.perform(get("/discount/" + mainId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<nav class=\"jb-breadcrumb\" aria-label=\"breadcrumb\">")))
                .andExpect(content().string(containsString("更新：2026-12-30")))
                .andExpect(content().string(containsString("toggleSaveDeal()")))
                .andExpect(content().string(containsString("trackOutboundClick")))
                .andExpect(content().string(containsString("utm_source")))
                .andExpect(content().string(containsString("麥當勞【同商戶推薦】")))
                .andExpect(content().string(containsString("麥當勞【同商戶第二推薦】")))
                .andExpect(content().string(containsString("KFC【同分類推薦】")))
                .andExpect(content().string(not(containsString("豐澤【完全唔同分類電器】"))));
    }

    @Test
    void paginationOmitsNegativePageLinkAndEmptySearchSuggestsMatchingGuide() throws Exception {
        for (int i = 1; i <= 26; i++) {
            Discount d = new Discount();
            d.setTitle("惠康【快閃搶購 #" + i + "】");
            d.setMerchant("惠康");
            d.setCategory("supermarket");
            d.setStatus("PUBLISHED");
            d.setEndDate(Discount.todayHk().plusDays(1));
            discountRepository.save(d);
        }

        mockMvc.perform(get("/ending-soon"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("page=-1"))))
                .andExpect(content().string(containsString("aria-disabled=\"true\">上一頁</span>")));

        mockMvc.perform(get("/search").param("keyword", "7-Eleven"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/guides/mannings-yuu")))
                .andExpect(content().string(containsString("search_zero_results")));
    }

    @Test
    void manifestMimeDefaultOgImageSavedPageAndAdminNoindexWork() throws Exception {
        mockMvc.perform(get("/site.webmanifest"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/manifest+json"));

        mockMvc.perform(get("/og-default.png"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/about"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("property=\"og:site_name\" content=\"JetsoBanana\"")))
                .andExpect(content().string(containsString(base + "/og-default.png")));

        mockMvc.perform(get("/saved"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<meta name=\"robots\" content=\"noindex, follow\">")))
                .andExpect(content().string(containsString("我的收藏")));

        Cookie adminCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken("testadmin"));
        mockMvc.perform(get("/daybuy-hq").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"));

        assertEquals("https://t.me/jetsobanana", AnalyticsModelAdvice.sanitizeTelegramUrl(" https://t.me/jetsobanana "));
        assertEquals("", AnalyticsModelAdvice.sanitizeTelegramUrl("javascript:alert(1)"));
        assertEquals("", AnalyticsModelAdvice.sanitizeTelegramUrl("https://example.com/channel"));
    }
}
