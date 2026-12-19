package com.discount.discount_web;

import com.discount.discount_web.config.AnalyticsModelAdvice;
import com.discount.discount_web.security.JwtUtil;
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
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@TestPropertySource(properties = "daybuy.analytics.ga-id=G-TEST123456")
class Ga4AnalyticsTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JwtUtil jwtUtil;

    private MockMvc mockMvc;
    private Cookie adminCookie;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        adminCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken("testadmin"));
    }

    @Test
    void publicPagesIncludeGa4SnippetWhenConfigured() throws Exception {
        for (String path : new String[]{"/", "/merchants", "/privacy", "/guides"}) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("https://www.googletagmanager.com/gtag/js?id=G-TEST123456")))
                    .andExpect(content().string(containsString("gtag('config', \"G-TEST123456\")")));
        }
    }

    @Test
    void adminAndLoginPagesExcludeGa4Snippet() throws Exception {
        mockMvc.perform(get("/daybuy-hq").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("googletagmanager.com"))));

        mockMvc.perform(get("/daybuy-hq/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("googletagmanager.com"))));
    }

    @Test
    void sanitizeGaIdRejectsMalformedValues() {
        assertEquals("G-ABCD123456", AnalyticsModelAdvice.sanitizeGaId("  G-ABCD123456  "));
        assertEquals("", AnalyticsModelAdvice.sanitizeGaId(""));
        assertEquals("", AnalyticsModelAdvice.sanitizeGaId(null));
        assertEquals("", AnalyticsModelAdvice.sanitizeGaId("UA-12345-1"));
        assertEquals("", AnalyticsModelAdvice.sanitizeGaId("G-BAD\"><script>alert(1)</script>"));
    }
}
