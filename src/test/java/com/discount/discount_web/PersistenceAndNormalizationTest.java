package com.discount.discount_web;

import com.discount.discount_web.config.DbColumnFixer;
import com.discount.discount_web.controller.PageController;
import com.discount.discount_web.model.Discount;
import com.discount.discount_web.model.LoginAttemptRecord;
import com.discount.discount_web.model.RevokedToken;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.repository.LoginAttemptRepository;
import com.discount.discount_web.repository.RevokedTokenRepository;
import com.discount.discount_web.security.JwtUtil;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class PersistenceAndNormalizationTest {

    private static final Pattern CSRF_INPUT = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private RevokedTokenRepository revokedTokenRepository;

    @Autowired
    private LoginAttemptRepository loginAttemptRepository;

    @Autowired
    private DbColumnFixer dbColumnFixer;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private PageController pageController;

    private MockMvc mockMvc;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        discountRepository.deleteAll();
        revokedTokenRepository.deleteAll();
        loginAttemptRepository.deleteAll();
        ((Map<?, ?>) ReflectionTestUtils.getField(jwtUtil, "revokedTokens")).clear();
        ((Map<?, ?>) ReflectionTestUtils.getField(pageController, "loginAttempts")).clear();
    }

    @Test
    void dbColumnFixerNormalizesLegacyJhcTitlesAndMerchantsIdempotently() {
        Discount d1 = new Discount();
        d1.setTitle("JHC真好城【MAMA 泰式香濃船麵】");
        d1.setMerchant("JHC真好城");
        Long id1 = discountRepository.save(d1).getId();

        Discount d2 = new Discount();
        d2.setTitle("JHC 真好城 週末激減");
        d2.setMerchant("JHC");
        Long id2 = discountRepository.save(d2).getId();

        Discount d3 = new Discount();
        d3.setTitle("豐澤【Lenovo Yoga】");
        d3.setMerchant("豐澤官方Facebook");
        Long id3 = discountRepository.save(d3).getId();

        dbColumnFixer.run(new DefaultApplicationArguments());
        dbColumnFixer.run(new DefaultApplicationArguments());

        Discount r1 = discountRepository.findById(id1).orElseThrow();
        Discount r2 = discountRepository.findById(id2).orElseThrow();
        Discount r3 = discountRepository.findById(id3).orElseThrow();

        assertEquals("JHC 日本城【MAMA 泰式香濃船麵】", r1.getTitle());
        assertEquals("JHC 日本城", r1.getMerchant());
        assertEquals("JHC 日本城 週末激減", r2.getTitle());
        assertEquals("JHC 日本城", r2.getMerchant());
        assertEquals("豐澤", r3.getMerchant());
    }

    @Test
    void revokedJwtPersistsAndReloadsAfterCacheClear() {
        revokedTokenRepository.save(new RevokedToken("expired-jti", System.currentTimeMillis() - 10_000));
        String token = jwtUtil.generateToken("testadmin");
        jwtUtil.revokeToken(token);

        assertEquals(1, revokedTokenRepository.count());

        // Simulate restart: clear in-memory cache and reload from DB
        ((Map<?, ?>) ReflectionTestUtils.getField(jwtUtil, "revokedTokens")).clear();
        jwtUtil.loadRevokedTokensFromDb();

        assertThrows(JwtException.class, () -> jwtUtil.validateTokenAndGetUsername(token));
    }

    @Test
    void loginLockoutPersistsAndReloadsAfterCacheClear() throws Exception {
        String ip = "198.51.100.123";
        long futureLock = System.currentTimeMillis() + 60_000;
        loginAttemptRepository.save(new LoginAttemptRecord(ip, 0, futureLock, System.currentTimeMillis()));
        loginAttemptRepository.save(new LoginAttemptRecord("198.51.100.124", 0, System.currentTimeMillis() - 1_000, System.currentTimeMillis() - 100_000));

        pageController.loadLoginAttemptsFromDb();

        assertTrue(loginAttemptRepository.existsById(ip));
        assertFalse(loginAttemptRepository.existsById("198.51.100.124"));

        MvcResult loginPage = mockMvc.perform(get("/daybuy-hq/login")).andExpect(status().isOk()).andReturn();
        Matcher m = CSRF_INPUT.matcher(loginPage.getResponse().getContentAsString());
        assertTrue(m.find());
        MockHttpSession session = (MockHttpSession) loginPage.getRequest().getSession(false);

        // Even with correct credentials, reloaded locked IP is rejected
        mockMvc.perform(post("/daybuy-hq/doLogin")
                        .session(session)
                        .header("X-Forwarded-For", ip)
                        .param("_csrf", m.group(1))
                        .param("username", "testadmin")
                        .param("password", "testpass123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/daybuy-hq/login?error=true"));
    }
}
