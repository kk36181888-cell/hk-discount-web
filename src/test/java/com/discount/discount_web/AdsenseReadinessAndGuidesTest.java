package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.security.JwtUtil;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class AdsenseReadinessAndGuidesTest {

    private static final String ADSENSE_SCRIPT_URL =
            "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js?client=ca-pub-8900210239413406";

    private static final String[] NEW_GUIDE_PATHS = {
            "/guides/credit-card-rebate",
            "/guides/delivery-savings",
            "/guides/online-shopping",
            "/guides/drugstore-compare",
            "/guides/seasonal-shopping"
    };

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Value("${daybuy.site.base-url}")
    private String baseUrl;

    @Value("${daybuy.admin.username}")
    private String adminUsername;

    private MockMvc mockMvc;
    private String base;
    private Cookie adminCookie;

    @BeforeEach
    void setup() {
        base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        adminCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken(adminUsername));
        discountRepository.deleteAll();
    }

    @Test
    void adsTxtServesValidGooglePublisherLine() throws Exception {
        mockMvc.perform(get("/ads.txt"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("google.com, pub-8900210239413406, DIRECT, f08c47fec0942fa0")));
    }

    @Test
    void publicPagesIncludeAdsenseScriptExactlyOnce() throws Exception {
        Discount d = new Discount();
        d.setTitle("惠康精選測試優惠");
        d.setMerchant("惠康");
        d.setCategory("supermarket");
        d.setStatus("PUBLISHED");
        Discount saved = discountRepository.save(d);

        String[] publicPaths = {
                "/",
                "/supermarket",
                "/merchants",
                "/guides",
                "/about",
                "/faq",
                "/contact",
                "/privacy",
                "/discount/" + saved.getId(),
                "/guides/yuu-stamps",
                "/guides/pns-codes",
                "/guides/supermarket-tips",
                "/guides/supermarket-bogo",
                "/guides/fastfood-lunch",
                "/guides/mannings-yuu",
                "/guides/credit-card-rebate",
                "/guides/delivery-savings",
                "/guides/online-shopping",
                "/guides/drugstore-compare",
                "/guides/seasonal-shopping"
        };

        for (String path : publicPaths) {
            String html = mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            assertEquals(1, countOccurrences(html, ADSENSE_SCRIPT_URL),
                    "Expected exactly one AdSense script tag on " + path);
        }
    }

    @Test
    void adminAndLoginPagesExcludeAdsenseScript() throws Exception {
        mockMvc.perform(get("/daybuy-hq").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("adsbygoogle.js"))));

        mockMvc.perform(get("/daybuy-hq/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("adsbygoogle.js"))));

        mockMvc.perform(get("/daybuy-hq/review").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("adsbygoogle.js"))));

        mockMvc.perform(get("/daybuy-hq/messages").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("adsbygoogle.js"))));
    }

    @Test
    void newOriginalGuidesRenderWithCanonicalAndAppearInIndexAndSitemap() throws Exception {
        for (String path : NEW_GUIDE_PATHS) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + base + path + "\"")))
                    .andExpect(content().string(containsString(ADSENSE_SCRIPT_URL)));
        }

        String guidesHtml = mockMvc.perform(get("/guides"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        for (String path : NEW_GUIDE_PATHS) {
            assertEquals(1, countOccurrences(guidesHtml, "href=\"" + path + "\""),
                    "Expected guide card link on /guides for " + path);
        }

        String sitemapXml = mockMvc.perform(get("/sitemap.xml"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        for (String path : NEW_GUIDE_PATHS) {
            assertEquals(1, countOccurrences(sitemapXml, "<loc>" + base + path + "</loc>"),
                    "Expected sitemap entry for " + path);
        }
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) != -1) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
