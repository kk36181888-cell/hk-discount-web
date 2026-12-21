package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.service.MerchantNames;
import com.discount.discount_web.service.SearchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class SeoGuidesAndTier1MerchantsTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private SearchService searchService;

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
    void newSeoGuidesRenderWithCanonicalAndAppearInSitemap() throws Exception {
        String[] paths = {"/guides/supermarket-bogo", "/guides/fastfood-lunch", "/guides/mannings-yuu"};
        for (String path : paths) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + base + path + "\"")));
        }

        mockMvc.perform(get("/guides"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/guides/supermarket-bogo")))
                .andExpect(content().string(containsString("/guides/fastfood-lunch")))
                .andExpect(content().string(containsString("/guides/mannings-yuu")));

        mockMvc.perform(get("/sitemap.xml"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/guides/supermarket-bogo")))
                .andExpect(content().string(containsString("/guides/fastfood-lunch")))
                .andExpect(content().string(containsString("/guides/mannings-yuu")));
    }

    @Test
    void tier1MerchantsNormalizeAndSearchByHkAliases() {
        assertEquals("美心 MX", MerchantNames.canonical("美心MX"));
        assertEquals("美心 MX", MerchantNames.canonical("Maxim's MX"));
        assertEquals("UNIQLO", MerchantNames.canonical("優衣庫"));
        assertEquals("759阿信屋", MerchantNames.canonical("阿信屋"));
        assertEquals("AEON", MerchantNames.canonical("永旺"));

        Discount u = new Discount();
        u.setTitle("UNIQLO 限定減價羽絨外套");
        u.setMerchant("UNIQLO");
        u.setCategory("warehouse");
        u.setStatus("PUBLISHED");
        discountRepository.save(u);

        Discount mx = new Discount();
        mx.setTitle("美心 MX 平日午市特價飯");
        mx.setMerchant("美心 MX");
        mx.setCategory("dining");
        mx.setStatus("PUBLISHED");
        discountRepository.save(mx);

        assertEquals(1, searchService.search("u記 羽絨", "latest", PageRequest.of(0, 20)).getTotalElements());
        assertEquals(1, searchService.search("mx 午市", "latest", PageRequest.of(0, 20)).getTotalElements());
    }
}
