package com.discount.discount_web.controller;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import com.discount.discount_web.service.MerchantNames;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 🔍 SEO 基礎建設 (2026-10-23 新增)
 * - /sitemap.xml：動態產生，列出主要頁面 + 所有未過期優惠詳情頁，畀 Google 收錄
 * - /robots.txt：放行前台、擋後台，並指返去 sitemap
 * - /site.webmanifest：以標準 application/manifest+json 回傳
 * 網站正式網址可用環境變數 DAYBUY_BASE_URL 覆蓋 (application.properties: daybuy.site.base-url)
 */
@RestController
public class SeoController {

    private static final String STATIC_CONTENT_LASTMOD = "2026-12-30";

    @Autowired
    private DiscountRepository discountRepository;

    @Value("${daybuy.site.base-url:https://jetsobanana.com}")
    private String baseUrl;

    private String base() {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    // 💓 極輕量健康檢查端點（唔查 DB，專供 Render / 外部保溫 ping 使用）
    @GetMapping(value = "/healthz", produces = MediaType.TEXT_PLAIN_VALUE)
    public String healthz() {
        return "ok\n";
    }

    // 📱 以標準 application/manifest+json 回傳 Web App Manifest（避免預設 application/octet-stream）
    @GetMapping(value = "/site.webmanifest", produces = "application/manifest+json;charset=UTF-8")
    public String webManifest(HttpServletResponse response) throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "public, max-age=86400");
        ClassPathResource resource = new ClassPathResource("static/site.webmanifest");
        return resource.getContentAsString(StandardCharsets.UTF_8);
    }

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public String robots(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "public, max-age=3600");
        return "User-agent: *\n"
                + "Allow: /\n"
                + "Disallow: /daybuy-hq/\n"
                + "\n"
                + "Sitemap: " + base() + "/sitemap.xml\n";
    }

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    public String sitemap(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "public, max-age=60");
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");

        String today = Discount.todayHk().toString();
        addUrl(xml, base() + "/", today, "1.0");
        addUrl(xml, base() + "/supermarket", today, "0.9");
        addUrl(xml, base() + "/dining", today, "0.9");
        addUrl(xml, base() + "/warehouse", today, "0.9");
        addUrl(xml, base() + "/others", today, "0.9");
        addUrl(xml, base() + "/ending-soon", today, "0.8");
        addUrl(xml, base() + "/bogo", today, "0.8");
        addUrl(xml, base() + "/merchants", today, "0.9");
        addUrl(xml, base() + "/faq", STATIC_CONTENT_LASTMOD, "0.5");
        addUrl(xml, base() + "/privacy", STATIC_CONTENT_LASTMOD, "0.5");
        addUrl(xml, base() + "/about", STATIC_CONTENT_LASTMOD, "0.5");
        addUrl(xml, base() + "/contact", STATIC_CONTENT_LASTMOD, "0.5");
        addUrl(xml, base() + "/guides", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/yuu-stamps", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/pns-codes", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/supermarket-tips", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/supermarket-bogo", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/fastfood-lunch", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/mannings-yuu", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/credit-card-rebate", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/delivery-savings", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/online-shopping", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/drugstore-compare", STATIC_CONTENT_LASTMOD, "0.7");
        addUrl(xml, base() + "/guides/seasonal-shopping", STATIC_CONTENT_LASTMOD, "0.7");

        Set<String> activeMerchants = new LinkedHashSet<>();
        for (Discount d : discountRepository.findAllByOrderByIdDesc()) {
            // 待審草稿 (PENDING) 唔好入 sitemap
            if (!d.isExpired() && d.isPublished()) {
                String lastmod = d.getScrapedAt() != null
                        ? d.getScrapedAt().toLocalDate().toString()
                        : (d.getCreatedAt() != null ? d.getCreatedAt().toLocalDate().toString() : null);
                addUrl(xml, base() + "/discount/" + d.getId(), lastmod, "0.8");
                String m = MerchantNames.canonical(d.getMerchantDisplay());
                if (m != null && !m.isBlank()) {
                    activeMerchants.add(m);
                }
            }
        }
        for (String merchant : activeMerchants) {
            addUrl(xml, base() + "/merchant/" + UriUtils.encodePathSegment(merchant, StandardCharsets.UTF_8), today, "0.7");
        }

        xml.append("</urlset>\n");
        return xml.toString();
    }

    private void addUrl(StringBuilder xml, String loc, String lastmod, String priority) {
        xml.append("  <url>\n");
        xml.append("    <loc>").append(escapeXml(loc)).append("</loc>\n");
        if (lastmod != null) {
            xml.append("    <lastmod>").append(escapeXml(lastmod)).append("</lastmod>\n");
        }
        xml.append("    <priority>").append(escapeXml(priority)).append("</priority>\n");
        xml.append("  </url>\n");
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
