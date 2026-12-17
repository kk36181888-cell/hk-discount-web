package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.security.JwtUtil;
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

import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class HighPriorityFixesTest {

    private static final Pattern CSRF_INPUT = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private JwtUtil jwtUtil;

    private MockMvc mockMvc;
    private Cookie adminCookie;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        adminCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken("testadmin"));
        discountRepository.deleteAll();
    }

    @Test
    void pendingDealReturns404ForPublicAndDoesNotIncrementViews() throws Exception {
        Discount pending = new Discount();
        pending.setTitle("未審核草稿");
        pending.setStatus("PENDING");
        pending.setDescription("<p>安全內文</p><script>alert(1)</script>");
        pending.setViewCount(0);
        Long id = discountRepository.save(pending).getId();

        mockMvc.perform(get("/discount/" + id))
                .andExpect(status().isNotFound());
        assertEquals(0, discountRepository.findById(id).orElseThrow().getViewCount());

        // Admin can still preview sanitized draft without incrementing view count
        mockMvc.perform(get("/discount/" + id).cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("安全內文")))
                .andExpect(content().string(not(containsString("alert(1)"))));
        assertEquals(0, discountRepository.findById(id).orElseThrow().getViewCount());
    }

    @Test
    void publishedDealIncrementsViewCount() throws Exception {
        Discount published = new Discount();
        published.setTitle("已公開優惠");
        published.setStatus("PUBLISHED");
        published.setViewCount(3);
        Long id = discountRepository.save(published).getId();

        mockMvc.perform(get("/discount/" + id))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("瀏覽 4 次")));
        assertEquals(4, discountRepository.findById(id).orElseThrow().getViewCount());
    }

    @Test
    void spoofingLeftmostXForwardedForCannotBypassLoginLockout() throws Exception {
        MvcResult loginPage = mockMvc.perform(get("/daybuy-hq/login")).andExpect(status().isOk()).andReturn();
        Matcher m = CSRF_INPUT.matcher(loginPage.getResponse().getContentAsString());
        assertTrue(m.find());
        String csrf = m.group(1);
        MockHttpSession session = (MockHttpSession) loginPage.getRequest().getSession(false);

        String realClientIp = "198.51.100.77";
        for (int i = 1; i <= 5; i++) {
            mockMvc.perform(post("/daybuy-hq/doLogin")
                            .session(session)
                            .header("X-Forwarded-For", "192.0.2." + i + ", " + realClientIp)
                            .param("_csrf", csrf)
                            .param("username", "testadmin")
                            .param("password", "wrong-" + i))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/daybuy-hq/login?error=true"));
        }

        // 6th attempt with a different spoofed leftmost IP but same real IP is locked even with correct password
        mockMvc.perform(post("/daybuy-hq/doLogin")
                        .session(session)
                        .header("X-Forwarded-For", "192.0.2.99, " + realClientIp)
                        .param("_csrf", csrf)
                        .param("username", "testadmin")
                        .param("password", "testpass123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/daybuy-hq/login?error=true"));
    }

    @Test
    void xForwardedForIgnoredWhenRemoteAddrIsNotTrustedProxy() throws Exception {
        MvcResult loginPage = mockMvc.perform(get("/daybuy-hq/login")).andExpect(status().isOk()).andReturn();
        Matcher m = CSRF_INPUT.matcher(loginPage.getResponse().getContentAsString());
        assertTrue(m.find());
        String csrf = m.group(1);
        MockHttpSession session = (MockHttpSession) loginPage.getRequest().getSession(false);

        String directPublicIp = "198.51.100.88";
        for (int i = 1; i <= 5; i++) {
            mockMvc.perform(post("/daybuy-hq/doLogin")
                            .session(session)
                            .with(req -> {
                                req.setRemoteAddr(directPublicIp);
                                return req;
                            })
                            .header("X-Forwarded-For", "192.0.2." + i)
                            .param("_csrf", csrf)
                            .param("username", "testadmin")
                            .param("password", "wrong-" + i))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/daybuy-hq/login?error=true"));
        }

        // Same direct public IP must be locked regardless of spoofed X-Forwarded-For
        mockMvc.perform(post("/daybuy-hq/doLogin")
                        .session(session)
                        .with(req -> {
                            req.setRemoteAddr(directPublicIp);
                            return req;
                        })
                        .header("X-Forwarded-For", "192.0.2.200")
                        .param("_csrf", csrf)
                        .param("username", "testadmin")
                        .param("password", "testpass123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/daybuy-hq/login?error=true"));
    }

    @Test
    void ingestEndpointDemotesStaleDatelessDeals() throws Exception {
        Discount stale = new Discount();
        stale.setTitle("46 日無日期舊帖");
        stale.setStatus("PUBLISHED");
        stale.setCreatedAt(LocalDateTime.now(Discount.HK_ZONE).minusDays(46));
        Long staleId = discountRepository.save(stale).getId();

        mockMvc.perform(post("/api/ingest/run").header("X-Ingest-Key", "testkey"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"demotedDateless\":1")))
                .andExpect(content().string(containsString("\"sources\":[]")));

        assertEquals("PENDING", discountRepository.findById(staleId).orElseThrow().getStatus());
    }

    @Test
    void deleteAllEndpointIsRemovedAndPreservesDeals() throws Exception {
        Discount d = new Discount();
        d.setTitle("唔應該被清空");
        d.setStatus("PUBLISHED");
        discountRepository.save(d);

        MvcResult admin = mockMvc.perform(get("/daybuy-hq").cookie(adminCookie))
                .andExpect(status().isOk())
                .andReturn();
        Matcher m = CSRF_INPUT.matcher(admin.getResponse().getContentAsString());
        assertTrue(m.find());
        MockHttpSession session = (MockHttpSession) admin.getRequest().getSession(false);

        int statusCode = mockMvc.perform(post("/daybuy-hq/delete-all")
                        .cookie(adminCookie)
                        .session(session)
                        .param("_csrf", m.group(1)))
                .andReturn().getResponse().getStatus();

        assertTrue(statusCode == 404 || statusCode == 405, "Expected 404/405 for removed delete-all endpoint, got " + statusCode);
        assertEquals(1, discountRepository.count());
    }
}
