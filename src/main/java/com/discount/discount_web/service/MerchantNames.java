package com.discount.discount_web.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 🏪 商戶名正規化：同一個真實商戶喺唔同草稿入面寫法唔同（例如 JHC / JHC真好城 / JHC 日本城、
 * 百佳 / 百佳 PARKnSHOP、豐澤 / 豐澤官方Facebook），前台會分裂成多個入口，撳一個名睇唔晒全部優惠。
 * 呢度會去走多餘空白同尾部「官方Facebook／Facebook」，並以不分大小寫方式對應去同一個 canonical 名；
 * 未知商戶名照原樣返，唔好亂合併。
 */
public final class MerchantNames {

    private MerchantNames() {
    }

    private static final Pattern TRAILING_SOCIAL = Pattern.compile("\\s*(?:官方\\s*)?facebook\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Map<String, String> VARIANT_TO_CANONICAL = new LinkedHashMap<>();
    private static final Map<String, String> NORMALIZED_TO_CANONICAL = new LinkedHashMap<>();

    static {
        register("JHC", "JHC 日本城");
        register("JHC 真好城", "JHC 日本城");
        register("JHC真好城", "JHC 日本城");
        register("JHC日本城", "JHC 日本城");
        register("日本城", "JHC 日本城");
        register("百佳 PARKnSHOP", "百佳");
        register("百佳 ParknShop", "百佳");
        register("IKEA 宜家家居", "宜家");
        register("宜家家居", "宜家");
        register("IKEA", "宜家");
        register("屈臣氏 Watsons", "屈臣氏");
        register("實惠 Pricerite", "實惠");
        register("必勝客 Pizza Hut", "必勝客");
        register("Pizza Hut", "必勝客");
        register("豐澤 Fortress", "豐澤");
        register("豐澤官方Facebook", "豐澤");
        register("McDonald's", "麥當勞");
        register("Circle K", "OK便利店");
        register("Circle K Hong Kong", "OK便利店");
        register("香港百佳超級市場", "百佳");
        register("PARKnSHOP", "百佳");
        register("肯德基", "KFC");
        register("KFC Hong Kong", "KFC");
        register("7-11", "7-Eleven");
        register("7-Eleven Hong Kong", "7-Eleven");
        register("Café de Coral", "大家樂");
        register("Cafe de Coral", "大家樂");
        register("Fairwood", "大快活");
        register("Mannings", "萬寧");
        register("Best Mart 360", "優品360");
        register("Decathlon", "迪卡儂");
        register("Maxim's MX", "美心 MX");
        register("美心MX", "美心 MX");
        register("優衣庫", "UNIQLO");
        register("UNIQLO Hong Kong", "UNIQLO");
        register("759 阿信屋", "759阿信屋");
        register("阿信屋", "759阿信屋");
        register("永旺", "AEON");
        register("AEON Hong Kong", "AEON");
        register("Donki", "Don Don Donki");
        register("驚安之殿堂", "Don Don Donki");
        register("DON DON DONKI Hong Kong", "Don Don Donki");
        register("YATA", "一田");
        register("YATA 一田", "一田");
        register("一田百貨", "一田");
        register("一田超市", "一田");
        register("譚仔三哥米線", "譚仔三哥");
        register("TamJai SamGor", "譚仔三哥");
        register("三哥", "譚仔三哥");
        register("譚仔", "譚仔雲南米線");
        register("TamJai", "譚仔雲南米線");
        register("星巴克", "Starbucks");
        register("Starbucks Hong Kong", "Starbucks");
        register("香港星巴克", "Starbucks");
        register("Yoshinoya", "吉野家");
        register("吉野家香港", "吉野家");
        register("HKTV mall", "HKTVmall");
        register("HKTVmall 香港電視網購", "HKTVmall");
        register("Broadway", "百老匯");
        register("百老匯電器", "百老匯");
        register("Broadway Lifestyle", "百老匯");
    }

    private static void register(String variant, String canonical) {
        VARIANT_TO_CANONICAL.put(variant, canonical);
        NORMALIZED_TO_CANONICAL.put(normalizeKey(variant), canonical);
        NORMALIZED_TO_CANONICAL.put(normalizeKey(canonical), canonical);
    }

    private static String normalizeKey(String value) {
        return value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** 將任何寫法嘅商戶名轉做 canonical 名；null 照返 null，空白／未知照原樣返。 */
    public static String canonical(String name) {
        if (name == null) {
            return null;
        }
        String trimmed = name.trim();
        if (trimmed.isEmpty()) {
            return name;
        }
        String collapsed = trimmed.replaceAll("\\s+", " ");
        String stripped = TRAILING_SOCIAL.matcher(collapsed).replaceFirst("").trim();
        String candidate = stripped.isEmpty() ? collapsed : stripped;

        String mapped = NORMALIZED_TO_CANONICAL.get(normalizeKey(candidate));
        if (mapped != null) {
            return mapped;
        }
        String rawMapped = NORMALIZED_TO_CANONICAL.get(normalizeKey(collapsed));
        return rawMapped != null ? rawMapped : candidate;
    }

    /** 某 canonical 名對應嘅全部儲存寫法（canonical 本身行先），供商戶頁查詢用。 */
    public static List<String> variants(String canonicalName) {
        String canonical = canonical(canonicalName);
        List<String> result = new ArrayList<>();
        if (canonical != null && !canonical.isBlank()) {
            result.add(canonical);
        }
        for (Map.Entry<String, String> e : VARIANT_TO_CANONICAL.entrySet()) {
            if (e.getValue().equals(canonical) && !result.contains(e.getKey())) {
                result.add(e.getKey());
            }
        }
        return result;
    }
}
