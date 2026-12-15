package com.discount.discount_web;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.security.JwtUtil;
import com.discount.discount_web.service.DatelessExpiryService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class DatelessExpiryAndHealthzTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private DatelessExpiryService datelessExpiryService;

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
    void healthzReturnsOkWithoutAuth() throws Exception {
        mockMvc.perform(get("/healthz"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ok")));
    }

    @Test
    void demotesOnlyStaleDatelessPublishedDeals() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 3, 30);

        Discount staleDateless = new Discount();
        staleDateless.setTitle("舊無日期優惠");
        staleDateless.setStatus("PUBLISHED");
        staleDateless.setCreatedAt(now.minusDays(46));
        Long staleId = discountRepository.save(staleDateless).getId();

        Discount recentDateless = new Discount();
        recentDateless.setTitle("新無日期優惠");
        recentDateless.setStatus("PUBLISHED");
        recentDateless.setCreatedAt(now.minusDays(10));
        Long recentId = discountRepository.save(recentDateless).getId();

        Discount datedOld = new Discount();
        datedOld.setTitle("有明確結束日期舊優惠");
        datedOld.setStatus("PUBLISHED");
        datedOld.setEndDate(LocalDate.of(2026, 12, 31));
        datedOld.setCreatedAt(now.minusDays(60));
        Long datedId = discountRepository.save(datedOld).getId();

        int moved = datelessExpiryService.demoteStaleDatelessDeals(now);
        assertEquals(1, moved);
        assertEquals("PENDING", discountRepository.findById(staleId).orElseThrow().getStatus());
        assertEquals("PUBLISHED", discountRepository.findById(recentId).orElseThrow().getStatus());
        assertEquals("PUBLISHED", discountRepository.findById(datedId).orElseThrow().getStatus());
    }

    @Test
    void adminPageShowsIdAccuratePublishedCountAndHidesBackfillButton() throws Exception {
        Discount pub = new Discount();
        pub.setTitle("公開測試");
        pub.setStatus("PUBLISHED");
        Long pubId = discountRepository.save(pub).getId();

        Discount pend = new Discount();
        pend.setTitle("待審測試");
        pend.setStatus("PENDING");
        discountRepository.save(pend);

        mockMvc.perform(get("/daybuy-hq").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("#" + pubId)))
                .andExpect(content().string(containsString("前台公開中 (<span>1</span>)")))
                .andExpect(content().string(not(containsString("一鍵將全部外部圖片轉入 Cloudinary"))));
    }
}
