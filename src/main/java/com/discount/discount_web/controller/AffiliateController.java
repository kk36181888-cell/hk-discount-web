package com.discount.discount_web.controller;

import com.discount.discount_web.service.AffiliateService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;

/**
 * 🔗 聯盟推廣安全跳轉端點（/go/{slug}）：
 * 只允許跳轉至預先透過環境變數配置好嘅合法 https 聯盟連結，拒絕開放跳轉，
 * 並附帶 X-Robots-Tag: noindex, nofollow 及記錄非爬蟲點擊統計。
 */
@Controller
public class AffiliateController {

    @Autowired
    private AffiliateService affiliateService;

    @GetMapping("/go/{slug}")
    public void redirect(@PathVariable String slug,
                         HttpServletRequest request,
                         HttpServletResponse response) {
        AffiliateService.Partner partner = affiliateService.findConfiguredBySlug(slug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到推廣連結"));

        if (!isBotUserAgent(request.getHeader("User-Agent"))) {
            affiliateService.recordClick(partner.slug());
        }

        response.setStatus(HttpStatus.FOUND.value());
        response.setHeader(HttpHeaders.LOCATION, partner.targetUrl());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate");
        response.setHeader("X-Robots-Tag", "noindex, nofollow");
    }

    private static boolean isBotUserAgent(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return false;
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        for (String marker : List.of(
                "bot", "crawler", "spider", "slurp", "bingpreview",
                "facebookexternalhit", "whatsapp", "telegrambot", "lighthouse",
                "uptimerobot", "headlesschrome")) {
            if (ua.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}
