package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.service.DatelessExpiryService;
import com.discount.discount_web.service.DescriptionCleaner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class SeoUxGrowthUpgradesTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private DatelessExpiryService datelessExpiryService;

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
    void homepageAndGuidesIncludeStructuredJsonLd() throws Exception {
        Discount d = new Discount();
        d.setTitle("惠康精選雪糕買一送一");
        d.setMerchant("惠康");
        d.setCategory("supermarket");
        d.setStatus("PUBLISHED");
        d.setImageUrl("https://res.cloudinary.com/demo/image/upload/sample.jpg");
        d.setEndDate(Discount.todayHk().plusDays(1));
        discountRepository.save(d);

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"@type\":\"WebSite\"")))
                .andExpect(content().string(containsString("\"@type\":\"SearchAction\"")))
                .andExpect(content().string(containsString("最新焦點搶先睇")))
                .andExpect(content().string(containsString("href=\"/ending-soon\"")))
                .andExpect(content().string(containsString("href=\"/bogo\"")));

        mockMvc.perform(get("/guides/credit-card-rebate"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"@type\":\"Article\"")))
                .andExpect(content().string(containsString("\"@type\":\"BreadcrumbList\"")));
    }

    @Test
    void endingSoonAndBogoPagesFilterCorrectlyAndAppearInSitemap() throws Exception {
        Discount urgentBogo = new Discount();
        urgentBogo.setTitle("萬寧出位價洗頭水買一送一");
        urgentBogo.setMerchant("萬寧");
        urgentBogo.setCategory("others");
        urgentBogo.setStatus("PUBLISHED");
        urgentBogo.setEndDate(Discount.todayHk().plusDays(2));
        discountRepository.save(urgentBogo);

        Discount longNormal = new Discount();
        longNormal.setTitle("豐澤冷氣機季節優惠");
        longNormal.setMerchant("豐澤");
        longNormal.setCategory("others");
        longNormal.setStatus("PUBLISHED");
        longNormal.setEndDate(Discount.todayHk().plusDays(20));
        discountRepository.save(longNormal);

        mockMvc.perform(get("/ending-soon"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + base + "/ending-soon\"")))
                .andExpect(content().string(containsString("萬寧出位價洗頭水買一送一")))
                .andExpect(content().string(not(containsString("豐澤冷氣機季節優惠"))));

        mockMvc.perform(get("/bogo"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + base + "/bogo\"")))
                .andExpect(content().string(containsString("萬寧出位價洗頭水買一送一")))
                .andExpect(content().string(not(containsString("豐澤冷氣機季節優惠"))));

        mockMvc.perform(get("/sitemap.xml"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<loc>" + base + "/ending-soon</loc>")))
                .andExpect(content().string(containsString("<loc>" + base + "/bogo</loc>")));
    }

    @Test
    void merchantPageRendersSeoIntroAndDetailStripsInternalPostedMarkerAndHasThreadsShare() throws Exception {
        Discount d = new Discount();
        d.setTitle("惠康週末優惠");
        d.setMerchant("惠康");
        d.setCategory("supermarket");
        d.setStatus("PUBLISHED");
        d.setDescription("<p>精選飲品減價。（帖文發佈於 2026-12-23）</p><p>帖文發佈於 2026-12-23</p>");
        Long id = discountRepository.save(d).getId();

        mockMvc.perform(get("/merchant/惠康"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("jb-merchant-intro")))
                .andExpect(content().string(containsString("/guides/supermarket-bogo")));

        mockMvc.perform(get("/discount/" + id))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("精選飲品減價")))
                .andExpect(content().string(not(containsString("帖文發佈於"))))
                .andExpect(content().string(containsString("shareThreads()")));
    }

    @Test
    void descriptionCleanerAndExpiredPurgeRetentionWorkProperly() {
        assertEquals("<p>優惠正價 $10</p>",
                DescriptionCleaner.stripInternalMarkers("<p>優惠正價 $10（帖文發佈於 2026-12-23）</p>"));
        assertEquals("<p>買傢俬送現金券。</p>",
                DescriptionCleaner.stripInternalMarkers("<p>買傢俬送現金券。原帖於2026-12-29發佈。</p>"));
        assertEquals("<p>限時優惠低至46折。</p>",
                DescriptionCleaner.stripInternalMarkers("<p>限時優惠低至46折。（2026年12月30日原帖）</p>"));

        LocalDate today = LocalDate.of(2026, 12, 24);

        Discount veryOld = new Discount();
        veryOld.setTitle("過期十日舊帖");
        veryOld.setStatus("PUBLISHED");
        veryOld.setEndDate(today.minusDays(10));
        Long oldId = discountRepository.save(veryOld).getId();

        Discount recentExpired = new Discount();
        recentExpired.setTitle("剛過期兩日緩衝帖");
        recentExpired.setStatus("PUBLISHED");
        recentExpired.setEndDate(today.minusDays(2));
        Long recentId = discountRepository.save(recentExpired).getId();

        int purged = datelessExpiryService.purgeOldExpiredDeals(today);
        assertEquals(1, purged);
        assertFalse(discountRepository.existsById(oldId));
        assertTrue(discountRepository.existsById(recentId));
    }

    @Test
    void googleSearchFaviconAssetsManifestAndOrganizationLogoWork() throws Exception {
        for (String asset : new String[]{
                "/favicon.ico",
                "/favicon-48x48.png",
                "/favicon-96x96.png",
                "/apple-touch-icon.png",
                "/icon-192.png",
                "/icon-512.png",
                "/site.webmanifest"
        }) {
            mockMvc.perform(get(asset))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/favicon.ico\"")))
                .andExpect(content().string(containsString("href=\"/favicon-48x48.png\"")))
                .andExpect(content().string(containsString("href=\"/icon-192.png\"")))
                .andExpect(content().string(containsString("href=\"/site.webmanifest\"")))
                .andExpect(content().string(containsString(base + "/icon-512.png")))
                .andExpect(content().string(not(containsString("data:image/svg+xml"))));
    }
}
