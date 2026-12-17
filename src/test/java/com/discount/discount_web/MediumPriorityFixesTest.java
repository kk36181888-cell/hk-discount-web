package com.discount.discount_web;

import com.discount.discount_web.model.ContactMessage;
import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.ContactMessageRepository;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.security.JwtUtil;
import com.discount.discount_web.service.SearchService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.util.List;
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
class MediumPriorityFixesTest {

    private static final Pattern CSRF_INPUT = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private DiscountRepository discountRepository;

    @Autowired
    private ContactMessageRepository contactMessageRepository;

    @Autowired
    private SearchService searchService;

    @Autowired
    private JwtUtil jwtUtil;

    private MockMvc mockMvc;
    private Cookie adminCookie;

    @BeforeEach
    void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        adminCookie = new Cookie("DAYBUY_ADMIN_TOKEN", jwtUtil.generateToken("testadmin"));
        discountRepository.deleteAll();
        contactMessageRepository.deleteAll();
    }

    @Test
    void searchWithoutKeywordRedirectsToHome() throws Exception {
        mockMvc.perform(get("/search"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));

        mockMvc.perform(get("/search").param("keyword", "   "))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void searchSupportsNavCategoryWordsAndIgnoresHtmlMarkup() {
        Discount dining = new Discount();
        dining.setTitle("午市套餐優惠");
        dining.setCategory("dining");
        dining.setDescription("<p style=\"color:red\" class=\"promo-box\">抵食午餐</p>");
        dining.setStatus("PUBLISHED");
        discountRepository.save(dining);

        Discount warehouse = new Discount();
        warehouse.setTitle("收納箱清貨");
        warehouse.setCategory("warehouse");
        warehouse.setStatus("PUBLISHED");
        discountRepository.save(warehouse);

        assertEquals(1, searchService.search("飲食", "latest", PageRequest.of(0, 20)).getTotalElements());
        assertEquals(1, searchService.search("家品", "latest", PageRequest.of(0, 20)).getTotalElements());
        assertEquals(1, searchService.search("開倉", "latest", PageRequest.of(0, 20)).getTotalElements());
        assertEquals(0, searchService.search("style", "latest", PageRequest.of(0, 20)).getTotalElements());
        assertEquals(0, searchService.search("promo-box", "latest", PageRequest.of(0, 20)).getTotalElements());
    }

    @Test
    void merchantPageMergesVariantsAndSupportsUnknownMerchantGroup() throws Exception {
        Discount jhc1 = new Discount();
        jhc1.setTitle("收納優惠一");
        jhc1.setMerchant("JHC真好城");
        jhc1.setStatus("PUBLISHED");
        discountRepository.save(jhc1);

        Discount jhc2 = new Discount();
        jhc2.setTitle("收納優惠二");
        jhc2.setMerchant("JHC 真好城");
        jhc2.setStatus("PUBLISHED");
        discountRepository.save(jhc2);

        Discount fortress = new Discount();
        fortress.setTitle("筆電優惠");
        fortress.setMerchant("豐澤官方Facebook");
        fortress.setStatus("PUBLISHED");
        discountRepository.save(fortress);

        Discount unknown = new Discount();
        unknown.setTitle("神秘快閃優惠");
        unknown.setStatus("PUBLISHED");
        discountRepository.save(unknown);

        mockMvc.perform(get("/merchant/JHC"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("JHC 日本城")))
                .andExpect(content().string(containsString("收納優惠一")))
                .andExpect(content().string(containsString("收納優惠二")));

        mockMvc.perform(get("/merchant/豐澤"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("筆電優惠")));

        mockMvc.perform(get("/merchant/其他商戶"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("神秘快閃優惠")));
    }

    @Test
    void detailPageHidesBlankSourceNameAndDoesNotAppendFacebook() throws Exception {
        Discount blankSource = new Discount();
        blankSource.setTitle("無來源優惠");
        blankSource.setSourceName("   ");
        blankSource.setSourceUrl("   ");
        blankSource.setStatus("PUBLISHED");
        Long blankId = discountRepository.save(blankSource).getId();

        Discount webSource = new Discount();
        webSource.setTitle("官網優惠");
        webSource.setSourceName("惠康官方網店");
        webSource.setStatus("PUBLISHED");
        Long webId = discountRepository.save(webSource).getId();

        mockMvc.perform(get("/discount/" + blankId))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("資料來源："))))
                .andExpect(content().string(not(containsString("去原帖睇詳情"))));

        mockMvc.perform(get("/discount/" + webId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("資料來源：<span>惠康官方網店</span>")))
                .andExpect(content().string(not(containsString("惠康官方網店 Facebook"))));
    }

    @Test
    void contactTruncatesLongNameAndContactAndAdminCanViewAndDeleteMessages() throws Exception {
        MvcResult form = mockMvc.perform(get("/contact")).andExpect(status().isOk()).andReturn();
        Matcher m = CSRF_INPUT.matcher(form.getResponse().getContentAsString());
        assertTrue(m.find());
        String csrf = m.group(1);
        MockHttpSession session = (MockHttpSession) form.getRequest().getSession(false);

        String longName = "N".repeat(250);
        String longContact = "c".repeat(250);

        mockMvc.perform(post("/contact")
                        .session(session)
                        .header("X-Forwarded-For", "198.51.100.42")
                        .param("_csrf", csrf)
                        .param("name", longName)
                        .param("contact", longContact)
                        .param("subject", "報料測試")
                        .param("message", "有一個新優惠"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("多謝你嘅留言")));

        List<ContactMessage> saved = contactMessageRepository.findAllByOrderByCreatedAtDesc();
        assertEquals(1, saved.size());
        assertEquals(200, saved.get(0).getName().length());
        assertEquals(200, saved.get(0).getContact().length());

        // Unauthenticated cannot view messages
        mockMvc.perform(get("/daybuy-hq/messages"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/daybuy-hq/login"));

        // Admin can view messages
        MvcResult msgPage = mockMvc.perform(get("/daybuy-hq/messages").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("報料測試")))
                .andExpect(content().string(containsString("有一個新優惠")))
                .andReturn();

        Matcher delCsrfMatcher = CSRF_INPUT.matcher(msgPage.getResponse().getContentAsString());
        assertTrue(delCsrfMatcher.find());
        MockHttpSession adminSession = (MockHttpSession) msgPage.getRequest().getSession(false);

        mockMvc.perform(post("/daybuy-hq/messages/delete/" + saved.get(0).getId())
                        .cookie(adminCookie)
                        .session(adminSession)
                        .param("_csrf", delCsrfMatcher.group(1)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/daybuy-hq/messages"));

        assertEquals(0, contactMessageRepository.count());
    }

    @Test
    void repositoryFiltersActiveDealsUsingSuppliedHkDate() {
        LocalDate cutoff = LocalDate.of(2026, 12, 18);
        Discount endingYesterday = new Discount();
        endingYesterday.setTitle("昨日完");
        endingYesterday.setEndDate(LocalDate.of(2026, 12, 17));
        endingYesterday.setStatus("PUBLISHED");
        discountRepository.save(endingYesterday);

        Discount endingToday = new Discount();
        endingToday.setTitle("今日完");
        endingToday.setEndDate(LocalDate.of(2026, 12, 18));
        endingToday.setStatus("PUBLISHED");
        discountRepository.save(endingToday);

        List<Discount> active = discountRepository.findAllPublished(cutoff);
        assertEquals(1, active.size());
        assertEquals("今日完", active.get(0).getTitle());
    }
}
