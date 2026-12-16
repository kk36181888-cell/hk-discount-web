package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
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
