package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.security.JwtUtil;
import com.discount.discount_web.service.ErrorAlertService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class HardeningAndMaintenanceTest {

    private static final Pattern CSRF_INPUT = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private ErrorAlertService errorAlertService;

    private MockMvc mockMvc;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        discountRepository.deleteAll();
    }

    private Cookie adminCookie() {
        return new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken("testadmin"));
    }

    private String extractCsrf(String html) {
        Matcher m = CSRF_INPUT.matcher(html);
        assertTrue(m.find(), "Expected _csrf token in HTML");
        return m.group(1);
    }

    @Test
    void sanitizeDescriptionStripsInlineStyleButKeepsClass() throws Exception {
        Cookie cookie = adminCookie();
        MvcResult admin = mockMvc.perform(get("/daybuy-hq").cookie(cookie))
                .andExpect(status().isOk())
                .andReturn();
        String csrf = extractCsrf(admin.getResponse().getContentAsString());
        MockHttpSession session = (MockHttpSession) admin.getRequest().getSession(false);

        mockMvc.perform(post("/daybuy-hq/add")
                        .cookie(cookie)
                        .session(session)
                        .param("_csrf", csrf)
                        .param("title", "樣式清洗測試")
                        .param("category", "others")
                        .param("promoPeriod", "即日起")
                        .param("description", "<p class=\"keep-me\" style=\"position:fixed;inset:0\"><strong>安全文字</strong></p>"))
                .andExpect(status().is3xxRedirection());

        Discount saved = discountRepository.findAll().get(0);
        assertTrue(saved.getDescription().contains("class=\"keep-me\""));
        assertTrue(saved.getDescription().contains("<strong>安全文字</strong>"));
        assertFalse(saved.getDescription().contains("style="));
    }

    @Test
    void logoutRevokesJwtAndSetsSecureSameSiteCookie() throws Exception {
        Cookie cookie = adminCookie();
        MvcResult admin = mockMvc.perform(get("/daybuy-hq").cookie(cookie))
                .andExpect(status().isOk())
                .andReturn();
        String csrf = extractCsrf(admin.getResponse().getContentAsString());
        MockHttpSession session = (MockHttpSession) admin.getRequest().getSession(false);

        MvcResult logoutRes = mockMvc.perform(post("/daybuy-hq/logout")
                        .cookie(cookie)
                        .session(session)
                        .header("X-Forwarded-Proto", "https")
                        .param("_csrf", csrf))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/daybuy-hq/login"))
                .andReturn();

        String setCookie = logoutRes.getResponse().getHeader("Set-Cookie");
        assertTrue(setCookie != null && setCookie.contains("Secure") && setCookie.contains("SameSite=Lax"),
                "Expected Secure and SameSite=Lax on logout cookie, got: " + setCookie);

        // Reusing the revoked token must fail
        mockMvc.perform(get("/daybuy-hq").cookie(cookie))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/daybuy-hq/login"));
    }

    @Test
    void jwtForDifferentUsernameIsRejected() throws Exception {
        Cookie wrongUserCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken("old-admin"));

        mockMvc.perform(get("/daybuy-hq").cookie(wrongUserCookie))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/daybuy-hq/login"));

        Discount pending = new Discount();
        pending.setTitle("待審草稿");
        pending.setStatus("PENDING");
        Long id = discountRepository.save(pending).getId();

        mockMvc.perform(get("/discount/" + id).cookie(wrongUserCookie))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminDeleteUsesTwoStepInlineConfirmWithoutNativeConfirm() throws Exception {
        Discount d = new Discount();
        d.setTitle("刪除確認測試");
        d.setStatus("PUBLISHED");
        discountRepository.save(d);

        mockMvc.perform(get("/daybuy-hq").cookie(adminCookie()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-two-step-delete")))
                .andExpect(content().string(not(containsString("confirm("))));
    }

    @Test
    void constantTimeEqualsAndIngestKeyWork() throws Exception {
        assertTrue(JwtUtil.constantTimeEquals("secret", "secret"));
        assertFalse(JwtUtil.constantTimeEquals("secret", "secre"));
        assertFalse(JwtUtil.constantTimeEquals("secret", "secret2"));
        assertFalse(JwtUtil.constantTimeEquals(null, "secret"));
        assertFalse(JwtUtil.constantTimeEquals("secret", null));

        mockMvc.perform(post("/api/ingest/run").header("X-Ingest-Key", "wrong"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/ingest/run").header("X-Ingest-Key", "testkey"))
                .andExpect(status().isOk());
    }

    @Test
    void categoryPagePaginatesAndClampsNegativePage() throws Exception {
        for (int i = 1; i <= 26; i++) {
            Discount d = new Discount();
            d.setTitle("超市優惠編號-" + String.format("%02d", i));
            d.setCategory("supermarket");
            d.setStatus("PUBLISHED");
            discountRepository.save(d);
        }

        String page0 = mockMvc.perform(get("/supermarket").param("page", "0"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("下一頁")))
                .andExpect(content().string(containsString("超市優惠編號-26")))
                .andExpect(content().string(not(containsString("超市優惠編號-01"))))
                .andReturn().getResponse().getContentAsString();
        assertEquals(24, page0.split("超市優惠編號-", -1).length - 1);

        String page1 = mockMvc.perform(get("/supermarket").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("超市優惠編號-01")))
                .andExpect(content().string(containsString("超市優惠編號-02")))
                .andExpect(content().string(not(containsString("超市優惠編號-26"))))
                .andReturn().getResponse().getContentAsString();
        assertEquals(2, page1.split("超市優惠編號-", -1).length - 1);

        // Negative page clamps to 0 without throwing
        mockMvc.perform(get("/supermarket").param("page", "-5"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("超市優惠編號-26")));
    }

    @Test
    void errorAlertServiceDisabledByDefault() {
        assertFalse(errorAlertService.isEnabled());
    }
}
