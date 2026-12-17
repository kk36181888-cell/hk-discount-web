package com.discount.discount_web;

import com.discount.discount_web.service.MerchantNames;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
