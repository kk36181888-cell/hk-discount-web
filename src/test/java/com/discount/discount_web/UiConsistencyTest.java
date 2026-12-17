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

import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class UiConsistencyTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Value("${daybuy.site.base-url}")
    private String baseUrl;

    private MockMvc mockMvc;
    private Long multiImageDealId;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        discountRepository.deleteAll();

        Discount d = new Discount();
        d.setTitle("豐澤聖誕精選優惠");
        d.setMerchant("豐澤");
        d.setCategory("others");
        d.setImageUrl("https://example.com/cover.jpg");
        d.setAdditionalImages("https://example.com/1.jpg\nhttps://example.com/2.jpg\nhttps://example.com/3.jpg");
        d.setDescription("<p>多款家電激減。</p>");
        d.setStatus("PUBLISHED");
        multiImageDealId = discountRepository.save(d).getId();
    }

    @Test
    void allInfoPagesUseUnifiedModernTemplateWithoutLegacyYellowHeader() throws Exception {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        List<String> infoRoutes = List.of(
                "/guides",
                "/guides/yuu-stamps",
                "/guides/pns-codes",
                "/guides/supermarket-tips",
                "/faq",
                "/about",
                "/privacy",
                "/contact"
        );
        for (String route : infoRoutes) {
            mockMvc.perform(get(route))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + base + route + "\"")))
                    .andExpect(content().string(containsString("property=\"og:title\"")))
                    .andExpect(content().string(containsString("property=\"og:description\"")))
                    .andExpect(content().string(containsString("property=\"og:type\"")))
                    .andExpect(content().string(containsString("property=\"og:url\" content=\"" + base + route + "\"")))
                    .andExpect(content().string(containsString("/site.css")))
                    .andExpect(content().string(containsString("class=\"jb-header\"")))
                    .andExpect(content().string(containsString("class=\"jb-nav\"")))
                    .andExpect(content().string(containsString("data-scroll-strip")))
                    .andExpect(content().string(containsString("<main class=\"container")))
                    .andExpect(content().string(containsString("class=\"jb-footer")))
                    .andExpect(content().string(containsString("id=\"jbBackToTop\"")))
                    .andExpect(content().string(not(containsString("top-header"))))
                    .andExpect(content().string(not(containsString("sub-nav"))))
                    .andExpect(content().string(not(containsString("#FFDE00"))));
        }
    }

    @Test
    void searchPageHasNoindexAndHomepageDoesNot() throws Exception {
        mockMvc.perform(get("/search").param("keyword", "豐澤"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<meta name=\"robots\" content=\"noindex, follow\">")));

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("name=\"robots\""))));
    }

    @Test
    void merchantsPageIncludesCompleteOpenGraphTags() throws Exception {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        mockMvc.perform(get("/merchants"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + base + "/merchants\"")))
                .andExpect(content().string(containsString("property=\"og:title\"")))
                .andExpect(content().string(containsString("property=\"og:description\"")))
                .andExpect(content().string(containsString("property=\"og:type\" content=\"website\"")))
                .andExpect(content().string(containsString("property=\"og:url\" content=\"" + base + "/merchants\"")));
    }

    @Test
    void imagelessDealCardDoesNotDuplicateTitle() throws Exception {
        Discount noImg = new Discount();
        noImg.setTitle("獨一無二無封面優惠標題");
        noImg.setMerchant("大家樂");
        noImg.setCategory("dining");
        noImg.setStatus("PUBLISHED");
        discountRepository.save(noImg);

        String html = mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        int occurrences = html.split("獨一無二無封面優惠標題", -1).length - 1;
        assertEquals(1, occurrences, "Imageless card should render title once instead of duplicating it");
    }

    @Test
    void adminExpiredPublishedDealDoesNotShowPublishedBadge() throws Exception {
        Discount expired = new Discount();
        expired.setTitle("已過期公開測試優惠");
        expired.setMerchant("百佳");
        expired.setCategory("supermarket");
        expired.setStatus("PUBLISHED");
        expired.setEndDate(LocalDate.now().minusDays(2));
        discountRepository.save(expired);

        Cookie adminCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken("testadmin"));
        String html = mockMvc.perform(get("/daybuy-hq").cookie(adminCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        int rowStart = html.indexOf("已過期公開測試優惠");
        int rowEnd = html.indexOf("</tr>", rowStart);
        String expiredRow = html.substring(rowStart, rowEnd);
        org.hamcrest.MatcherAssert.assertThat(expiredRow, containsString("已過期（前台已隱藏）"));
        org.hamcrest.MatcherAssert.assertThat(expiredRow, not(containsString("badge bg-success")));
    }

    @Test
    void navLabelsAndWarehouseHeadingStayConsistent() throws Exception {
        mockMvc.perform(get("/warehouse"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<span>家品開倉</span>")))
                .andExpect(content().string(containsString(">飲食</a>")));
    }

    @Test
    void detailMultiImageGalleryUsesDescriptiveAltText() throws Exception {
        mockMvc.perform(get("/discount/" + multiImageDealId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("jb-gallery-tile")))
                .andExpect(content().string(containsString("alt=\"豐澤聖誕精選優惠 優惠圖片 1\"")))
                .andExpect(content().string(not(containsString("alt=\"優惠圖片\""))));
    }
}
