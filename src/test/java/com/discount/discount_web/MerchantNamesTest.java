package com.discount.discount_web;

import com.discount.discount_web.service.MerchantNames;
import com.discount.discount_web.service.MerchantProfiles;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class MerchantNamesTest {

    @Test
    void canonicalMapsKnownVariants() {
        assertEquals("JHC 日本城", MerchantNames.canonical("JHC"));
        assertEquals("JHC 日本城", MerchantNames.canonical("JHC 真好城"));
        assertEquals("JHC 日本城", MerchantNames.canonical("JHC真好城"));
        assertEquals("JHC 日本城", MerchantNames.canonical("jhc"));
        assertEquals("百佳", MerchantNames.canonical("百佳 PARKnSHOP"));
        assertEquals("百佳", MerchantNames.canonical("百佳 ParknShop"));
        assertEquals("宜家", MerchantNames.canonical("IKEA 宜家家居"));
        assertEquals("宜家", MerchantNames.canonical("宜家家居"));
        assertEquals("宜家", MerchantNames.canonical("IKEA"));
        assertEquals("宜家", MerchantNames.canonical("ikea"));
        assertEquals("屈臣氏", MerchantNames.canonical("屈臣氏 Watsons"));
        assertEquals("實惠", MerchantNames.canonical("實惠 Pricerite"));
        assertEquals("必勝客", MerchantNames.canonical("必勝客 Pizza Hut"));
        assertEquals("必勝客", MerchantNames.canonical("pizza hut"));
        assertEquals("豐澤", MerchantNames.canonical("豐澤 Fortress"));
        assertEquals("豐澤", MerchantNames.canonical("豐澤官方Facebook"));
        assertEquals("麥當勞", MerchantNames.canonical("McDonald's"));
        assertEquals("萬寧", MerchantNames.canonical("萬寧官方 Facebook"));
    }

    @Test
    void canonicalLeavesUnknownNamesAlone() {
        assertEquals("惠康", MerchantNames.canonical("惠康"));
        assertEquals("JHC 日本城", MerchantNames.canonical("JHC 日本城"));
        assertNull(MerchantNames.canonical(null));
    }

    @Test
    void variantsCoverAllStoredSpellings() {
        assertEquals(List.of("JHC 日本城", "JHC", "JHC 真好城", "JHC真好城", "JHC日本城", "日本城"), MerchantNames.variants("JHC"));
        assertEquals(List.of("必勝客", "必勝客 Pizza Hut", "Pizza Hut"), MerchantNames.variants("Pizza Hut"));
        assertEquals(List.of("麥當勞", "McDonald's"), MerchantNames.variants("McDonald's"));
        assertEquals(List.of("惠康"), MerchantNames.variants("惠康"));
    }

    @Test
    void newTier2HkBrandsNormalizeAndHaveSeoProfiles() {
        assertEquals("一田", MerchantNames.canonical("YATA 一田"));
        assertEquals("一田", MerchantNames.canonical("一田百貨"));
        assertEquals("譚仔三哥", MerchantNames.canonical("TamJai SamGor"));
        assertEquals("譚仔雲南米線", MerchantNames.canonical("譚仔"));
        assertEquals("Starbucks", MerchantNames.canonical("星巴克"));
        assertEquals("吉野家", MerchantNames.canonical("Yoshinoya"));
        assertEquals("HKTVmall", MerchantNames.canonical("HKTV mall"));
        assertEquals("百老匯", MerchantNames.canonical("Broadway Lifestyle"));

        for (String brand : List.of("Don Don Donki", "一田", "譚仔三哥", "譚仔雲南米線", "Starbucks", "吉野家", "HKTVmall", "百老匯")) {
            assertNotNull(MerchantProfiles.find(brand), "Missing SEO profile for " + brand);
        }
    }
}
