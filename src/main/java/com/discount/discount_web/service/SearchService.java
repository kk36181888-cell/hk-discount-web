package com.discount.discount_web.service;

import com.discount.discount_web.model.Discount;
import com.discount.discount_web.repository.DiscountRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 🔍 搜尋服務（2026-10-28）：解決「逐字對標題＋描述」搵唔到嘢嘅問題。
 *
 * 以前：淨係標題 OR 描述 LIKE %關鍵字%，所以搵「漢堡」會 miss 晒
 * 標題寫「安格斯」「雞扒包」嘅優惠。
 *
 * 而家三層擴展：
 * 1. 欄位擴展：標題、描述、商戶、條款撮要、來源名一齊對。
 * 2. 同義詞擴展：通用詞對應站內實際出現嘅產品寫法（下便 SYNONYMS，越加越準）。
 * 3. 分類詞：餐飲／超市／倉庫／家居／其他 直接對返分類碼。
 *
 * 實作取捨：先用 findAllPublished() 拎前台可見嘅全部優惠再喺 Java 入面過濾，
 * 而唔係逐個同義詞打 JPQL。站內得幾百張優惠，呢個做法夠快又易維護；
 * 如果將來優惠過幾千張，就要改做數據庫全文檢索。
 */
@Service
public class SearchService {

    @Autowired
    private DiscountRepository discountRepository;

    /** 通用詞 → 站內實際產品寫法（key 同 value 全部用小寫比較）。 */
    private static final Map<String, List<String>> SYNONYMS = new LinkedHashMap<>();

    /** 中文分類詞 → 分類碼。 */
    private static final Map<String, String> CATEGORY_WORDS = new LinkedHashMap<>();

    static {
        SYNONYMS.put("漢堡", List.of("漢堡包", "安格斯", "雞扒包", "麥香雞", "芝士堡", "堡"));
        SYNONYMS.put("咖啡", List.of("咖啡", "拿鐵", "美式", "摩卡", "latte"));
        SYNONYMS.put("雞翼", List.of("雞翼", "雞翅"));
        SYNONYMS.put("雪糕", List.of("雪糕", "冰淇淋", "雪條", "霜淇淋"));
        SYNONYMS.put("披薩", List.of("披薩", "批薩", "pizza", "芝心批"));
        SYNONYMS.put("尿片", List.of("尿片", "紙尿片", "紙尿褲", "尿褲"));
        SYNONYMS.put("奶粉", List.of("奶粉", "配方奶粉"));
        SYNONYMS.put("早餐", List.of("早餐", "早市"));
        SYNONYMS.put("午餐", List.of("午餐", "午市"));
        SYNONYMS.put("下午茶", List.of("下午茶", "茶市"));
        SYNONYMS.put("晚餐", List.of("晚餐", "晚市"));
        SYNONYMS.put("汽水", List.of("汽水", "可樂", "梳打", "soda"));
        SYNONYMS.put("買一送一", List.of("買一送一", "買1送1", "bogo"));
        SYNONYMS.put("買1送1", List.of("買一送一", "買1送1", "bogo"));
        SYNONYMS.put("買二送一", List.of("買二送一", "買2送1"));
        SYNONYMS.put("買2送1", List.of("買二送一", "買2送1"));
        SYNONYMS.put("半價", List.of("半價", "5折", "五折", "50%"));
        SYNONYMS.put("5折", List.of("5折", "五折", "半價", "50%"));
        SYNONYMS.put("五折", List.of("五折", "5折", "半價", "50%"));
        SYNONYMS.put("星巴克", List.of("starbucks", "星巴克"));
        SYNONYMS.put("starbucks", List.of("starbucks", "星巴克"));
        SYNONYMS.put("譚仔", List.of("譚仔", "三哥", "譚仔三哥", "譚仔雲南米線", "tamjai"));
        SYNONYMS.put("譚仔三哥", List.of("譚仔三哥", "三哥", "譚仔", "samgor"));
        SYNONYMS.put("三哥", List.of("譚仔三哥", "三哥", "samgor"));
        SYNONYMS.put("一田", List.of("一田", "yata"));
        SYNONYMS.put("yata", List.of("一田", "yata"));
        SYNONYMS.put("吉野家", List.of("吉野家", "yoshinoya"));
        SYNONYMS.put("yoshinoya", List.of("吉野家", "yoshinoya"));
        SYNONYMS.put("hktvmall", List.of("hktvmall", "hktv", "香港電視"));
        SYNONYMS.put("hktv", List.of("hktvmall", "hktv"));
        SYNONYMS.put("百老匯", List.of("百老匯", "broadway"));
        SYNONYMS.put("broadway", List.of("百老匯", "broadway"));
        SYNONYMS.put("萬寧", List.of("萬寧", "mannings"));
        SYNONYMS.put("屈臣氏", List.of("屈臣氏", "watsons"));
        SYNONYMS.put("豐澤", List.of("豐澤", "fortress"));
        SYNONYMS.put("實惠", List.of("實惠", "pricerite"));
        SYNONYMS.put("大家樂", List.of("大家樂", "cafe de coral", "café de coral"));
        SYNONYMS.put("大快活", List.of("大快活", "fairwood"));
        SYNONYMS.put("必勝客", List.of("必勝客", "pizza hut", "pizza"));
        SYNONYMS.put("迪卡儂", List.of("迪卡儂", "decathlon"));
        SYNONYMS.put("優品360", List.of("優品360", "best mart 360"));
        SYNONYMS.put("m記", List.of("麥當勞", "mcdonald"));
        SYNONYMS.put("mcdonald", List.of("麥當勞", "mcdonald"));
        SYNONYMS.put("mcdonalds", List.of("麥當勞", "mcdonald"));
        SYNONYMS.put("麥當勞", List.of("麥當勞", "mcdonald"));
        SYNONYMS.put("pns", List.of("百佳", "parknshop", "pns"));
        SYNONYMS.put("parknshop", List.of("百佳", "parknshop", "pns"));
        SYNONYMS.put("百佳", List.of("百佳", "parknshop", "pns"));
        SYNONYMS.put("wellcome", List.of("惠康", "wellcome"));
        SYNONYMS.put("惠康", List.of("惠康", "wellcome"));
        SYNONYMS.put("kfc", List.of("kfc", "肯德基"));
        SYNONYMS.put("肯德基", List.of("kfc", "肯德基"));
        SYNONYMS.put("ok", List.of("ok便利店", "circle k"));
        SYNONYMS.put("ok便利店", List.of("ok便利店", "circle k"));
        SYNONYMS.put("circlek", List.of("ok便利店", "circle k"));
        SYNONYMS.put("circle", List.of("ok便利店", "circle k"));
        SYNONYMS.put("ikea", List.of("宜家", "ikea"));
        SYNONYMS.put("宜家", List.of("宜家", "ikea"));
        SYNONYMS.put("7仔", List.of("7-eleven", "7-11"));
        SYNONYMS.put("7-11", List.of("7-eleven", "7-11"));
        SYNONYMS.put("7-eleven", List.of("7-eleven", "7-11"));
        SYNONYMS.put("fortress", List.of("豐澤", "fortress"));
        SYNONYMS.put("pricerite", List.of("實惠", "pricerite"));
        SYNONYMS.put("watsons", List.of("屈臣氏", "watsons"));
        SYNONYMS.put("mannings", List.of("萬寧", "mannings"));
        SYNONYMS.put("jhc", List.of("jhc", "日本城"));
        SYNONYMS.put("日本城", List.of("jhc", "日本城"));
        SYNONYMS.put("pizza", List.of("必勝客", "pizza", "披薩"));
        SYNONYMS.put("fairwood", List.of("大快活", "fairwood"));
        SYNONYMS.put("decathlon", List.of("迪卡儂", "decathlon"));
        SYNONYMS.put("美心", List.of("美心", "mx", "maxim"));
        SYNONYMS.put("mx", List.of("美心", "mx", "maxim"));
        SYNONYMS.put("uniqlo", List.of("uniqlo", "優衣庫"));
        SYNONYMS.put("u記", List.of("uniqlo", "優衣庫"));
        SYNONYMS.put("優衣庫", List.of("uniqlo", "優衣庫"));
        SYNONYMS.put("759", List.of("759", "阿信屋"));
        SYNONYMS.put("阿信屋", List.of("759", "阿信屋"));
        SYNONYMS.put("aeon", List.of("aeon", "永旺"));
        SYNONYMS.put("永旺", List.of("aeon", "永旺"));
        SYNONYMS.put("donki", List.of("donki", "驚安", "don don donki"));
        SYNONYMS.put("驚安", List.of("donki", "驚安", "don don donki"));
        SYNONYMS.put("出位價", List.of("出位價", "萬寧"));

        CATEGORY_WORDS.put("餐飲", "dining");
        CATEGORY_WORDS.put("飲食", "dining");
        CATEGORY_WORDS.put("超市", "supermarket");
        CATEGORY_WORDS.put("便利店", "supermarket");
        CATEGORY_WORDS.put("倉庫", "warehouse");
        CATEGORY_WORDS.put("家居", "warehouse");
        CATEGORY_WORDS.put("家品", "warehouse");
        CATEGORY_WORDS.put("開倉", "warehouse");
        CATEGORY_WORDS.put("其他", "others");
    }

    public Page<Discount> search(String keyword, String sort, Pageable pageable) {
        String q = keyword == null ? "" : keyword.trim().toLowerCase();
        String[] rawTokens = q.isEmpty() ? new String[0] : q.split("\\s+");
        List<List<String>> tokenTermGroups = new ArrayList<>();
        List<String> tokenCategories = new ArrayList<>();
        for (String tok : rawTokens) {
            if (tok.isEmpty()) {
                continue;
            }
            List<String> terms = new ArrayList<>();
            terms.add(tok);
            terms.addAll(SYNONYMS.getOrDefault(tok, List.of()));
            tokenTermGroups.add(terms);
            tokenCategories.add(CATEGORY_WORDS.get(tok));
        }

        List<Discount> matched = new ArrayList<>();
        for (Discount d : discountRepository.findAllPublished()) {
            if (matchesAll(d, tokenTermGroups, tokenCategories)) {
                matched.add(d);
            }
        }

        if ("hot".equals(sort)) {
            matched.sort(Comparator.comparingInt(Discount::getViewCount).reversed()
                    .thenComparing(Comparator.comparing(Discount::getId).reversed()));
        } else {
            matched.sort(Comparator.comparing(Discount::getId).reversed());
        }

        int total = matched.size();
        int start = (int) Math.min(pageable.getOffset(), total);
        int end = Math.min(start + pageable.getPageSize(), total);
        return new PageImpl<>(matched.subList(start, end), pageable, total);
    }

    private boolean matchesAll(Discount d, List<List<String>> tokenTermGroups, List<String> tokenCategories) {
        if (tokenTermGroups.isEmpty()) {
            return false;
        }
        String rawDesc = d.getDescription();
        String plainDesc = (rawDesc == null || rawDesc.indexOf('<') < 0)
                ? rawDesc
                : org.jsoup.Jsoup.parse(rawDesc).text();
        String haystack = joinLower(d.getTitle(), plainDesc, d.getMerchant(), d.getMerchantDisplay(), d.getTerms(), d.getSourceName());

        for (int i = 0; i < tokenTermGroups.size(); i++) {
            String cat = tokenCategories.get(i);
            if (cat != null && cat.equals(d.getCategory())) {
                continue;
            }
            boolean tokenMatched = false;
            for (String term : tokenTermGroups.get(i)) {
                if (!term.isEmpty() && haystack.contains(term)) {
                    tokenMatched = true;
                    break;
                }
            }
            if (!tokenMatched) {
                return false;
            }
        }
        return true;
    }

    private String joinLower(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null) {
                sb.append(p.toLowerCase()).append(' ');
            }
        }
        return sb.toString();
    }
}
