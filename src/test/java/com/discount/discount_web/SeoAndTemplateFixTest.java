package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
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
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class SeoAndTemplateFixTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Value("${daybuy.site.base-url}")
    private String baseUrl;

    private MockMvc mockMvc;
    private Long dealId;
    private String base;

    @BeforeEach
    void setup() {
        base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        discountRepository.deleteAll();

        Discount d = new Discount();
        d.setTitle("百佳週末精選優惠");
        d.setMerchant("百佳 ParknShop");
        d.setCategory("supermarket");
        d.setDescription("<p>百佳週末限定，精選飲品買一送一，至 12 月 20 日止。</p>");
        d.setSourceName("百佳 Facebook");
        d.setSourceUrl("https://www.facebook.com/parknshophk/posts/123456");
        d.setStatus("PUBLISHED");
        dealId = discountRepository.save(d).getId();
    }

    @Test
    void homepageHasH1CanonicalAndNoButtonInsideAnchor() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<h1 class=\"jb-page-title\">")))
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + base + "/\"")))
                .andExpect(content().string(not(containsString("查看圖文詳情"))));
    }

    @Test
    void categoryPageHasDistinctTitleHeadingAndCanonical() throws Exception {
        mockMvc.perform(get("/supermarket"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<title>超市著數優惠 - JetsoBanana</title>")))
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + base + "/supermarket\"")))
                .andExpect(content().string(containsString("<span>超市著數</span>")));
    }

    @Test
    void detailPageHasDynamicOgDescriptionCanonicalNoEmptyImgAndNoDuplicateSourceLink() throws Exception {
        mockMvc.perform(get("/discount/" + dealId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + base + "/discount/" + dealId + "\"")))
                .andExpect(content().string(containsString("property=\"og:description\" content=\"百佳週末精選優惠｜百佳週末限定，精選飲品買一送一，至 12 月 20 日止。\"")))
                .andExpect(content().string(not(containsString("src=\"\""))))
                .andExpect(content().string(not(containsString("查看官方活動頁"))))
                .andExpect(content().string(containsString("去原帖睇詳情")));
    }

    @Test
    void sitemapIncludesCanonicalMerchantUrlAndEscapesAmpersand() throws Exception {
        Discount amp = new Discount();
        amp.setTitle("H&M 季尾減價");
        amp.setMerchant("H&M");
        amp.setCategory("others");
        amp.setStatus("PUBLISHED");
        discountRepository.save(amp);

        mockMvc.perform(get("/sitemap.xml"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/discount/" + dealId)))
                .andExpect(content().string(containsString("/merchant/%E7%99%BE%E4%BD%B3")))
                .andExpect(content().string(containsString("/merchant/H&amp;M")));
    }
}
