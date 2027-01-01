package com.discount.discount_web.service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 🏪 熱門商戶專頁原創 SEO 簡介與相關攻略內連：
 * 為主要香港商戶頁提供精簡、實用嘅買嘢貼士（換期日、儲分重點、防伏提示），
 * 提升商戶專頁搜尋排名與 Google AdSense 內容價值。
 */
public final class MerchantProfiles {

    public record Profile(String summary, String guidePath, String guideLabel) {}

    private static final Map<String, Profile> PROFILES = new LinkedHashMap<>();

    static {
        PROFILES.put("惠康", new Profile(
                "惠康超級市場每逢星期五早上更新每週推廣海報，涵蓋糧油雜貨、零食飲品買一送一及 yuu 會員額外積分優惠。買重貨或日用品前可配合指定信用卡折扣或 yuu 印花疊加，慳得更多。",
                "/guides/supermarket-bogo", "超市買一送一及出位價搶購攻略"));
        PROFILES.put("百佳", new Profile(
                "百佳超級市場（PARKnSHOP / FUSION / TASTE）每週五更換新期優惠，PNS 網購亦常設獨家滿額優惠碼及免運門檻。落單前建議對比門市價與網購折實價，並善用易賞錢積分。",
                "/guides/pns-codes", "網購優惠碼點用先唔會用錯"));
        PROFILES.put("萬寧", new Profile(
                "萬寧每逢星期三及週末常推出「出位價」、滿額送現金券及個人護理買一送一，全線消費同時支援儲 yuu 積分。買洗護、保健品或紙巾前睇實換期日同贈品回贈最划算。",
                "/guides/mannings-yuu", "萬寧出位價與 yuu 儲分攻略"));
        PROFILES.put("屈臣氏", new Profile(
                "屈臣氏定期推出個人護理、護膚品及保健品買二件平均價、指定品牌滿額送現金券及易賞錢會員日優惠。建議對比每 100ml 單位價及留意贈品門檻，折實往往平過門市正價。",
                "/guides/drugstore-compare", "屈臣氏、萬寧與藥房格價攻略"));
        PROFILES.put("7-Eleven", new Profile(
                "7-Eleven 便利店逢雙週更新限定推廣，包括 7-SELECT 組合餐、雪糕飲品快閃買一送一、$10 一口價及 yuu 印花換購。週末常有突發著數，買飲品小食前不妨先望一眼。",
                "/guides/mannings-yuu", "7-Eleven 與 yuu 儲分攻略"));
        PROFILES.put("OK便利店", new Profile(
                "OK便利店（Circle K）不定期推出 7 天限定雪糕飲品特價、人氣小食任選組合及 OK 齊齊印電子優惠券。買樽裝飲品及急凍雪糕遇上快閃價時，單價有時比大型超市更抵。",
                "/guides/supermarket-bogo", "香港超市與便利店搶購攻略"));
        PROFILES.put("優品360", new Profile(
                "優品360 主打日本、韓國及歐美進口零食、飲品、糧油與日用品，經常推出「2 件特價」及會員週日優惠。買餅乾、即食麵、燕麥奶同咖啡前值得同兩大超市一併格價。",
                "/guides/supermarket-tips", "超市格價 5 個習慣"));
        PROFILES.put("AEON", new Profile(
                "AEON 永旺百貨每逢星期三舉行「週三新鮮日」均一價特賣，每月 2 號及 20 號更有會員感謝日額外折扣，加上季節性日本食品節及家品推廣，買生鮮同日系家品特別抵。",
                "/guides/mannings-yuu", "AEON 週三新鮮日攻略"));
        PROFILES.put("759阿信屋", new Profile(
                "759阿信屋以產地直送零食、即食麵、急凍食品及糧油聞名，會員卡配合特定折實推廣（如 77 折、公價品加配優惠）經常出現全港底價，適合一次過補倉乾糧零食。",
                "/guides/supermarket-tips", "超市格價 5 個習慣"));
        PROFILES.put("麥當勞", new Profile(
                "麥當勞每週透過官方 App 發放多張電子優惠券，包括 $10 甜品小食、超值早晨套餐、平日抵食午餐及晚市分享桶。經 App 落單自取既免排隊又常享獨家折扣。",
                "/guides/fastfood-lunch", "香港快餐平日午市 $40 以下攻略"));
        PROFILES.put("KFC", new Profile(
                "KFC 肯德基定期推出「肯！抵 Deal」平日午市特價餐、$50 左右多人炸雞分享桶及 App 手機落單自取優惠。堂食或外賣自取前先打開優惠券對比套餐折實價最慳。",
                "/guides/delivery-savings", "香港外賣自取與堂食慳錢攻略"));
        PROFILES.put("大家樂", new Profile(
                "大家樂涵蓋早午茶晚四市優惠，包括平日超值午市餐、下午茶特價、火鍋／煲仔飯外賣回贈券及冬至新年早鳥盆菜。Club 100 會員配合手機落單常享額外折扣或電子印花。",
                "/guides/fastfood-lunch", "香港快餐平日午市 $40 以下攻略"));
        PROFILES.put("大快活", new Profile(
                "大快活主打港式燒味、焗飯及鐵板套餐，平日午市、茶市及官方 App 外賣自取經常有滿額減價或限定優惠價，並會推出季節性盆菜與節日外賣套裝。",
                "/guides/delivery-savings", "香港外賣自取與堂食慳錢攻略"));
        PROFILES.put("美心 MX", new Profile(
                "美心 MX 定期推出平日超值午市及晚市快餐優惠、指定支付工具滿額減價與節日應節外賣套裝，適合上班族平日搵平靚正堂食或外賣自取。",
                "/guides/fastfood-lunch", "香港快餐平日午市 $40 以下攻略"));
        PROFILES.put("必勝客", new Profile(
                "必勝客（Pizza Hut）提供平日一人午市套餐、外賣自取買一送一薄餅、多人派對套餐及 Hut Rewards 會員折扣。透過自家網站或 App 落單自取通常比第三方外賣平台平一截。",
                "/guides/delivery-savings", "香港外賣自取與堂食慳錢攻略"));
        PROFILES.put("豐澤", new Profile(
                "豐澤（Fortress）涵蓋冷氣、雪櫃、吸塵機、數碼產品及個人護理電器，網店及門市常設限時激減、信用卡簽賬回贈及易賞錢獎賞。買大家電前建議核對安裝費及舊機回收條款。",
                "/guides/online-shopping", "香港網購免運與家電防伏攻略"));
        PROFILES.put("實惠", new Profile(
                "實惠（Pricerite）主打香港蝸居傢俬、收納家品及小型家電，經常推出展銷場快閃優惠、送舊迎新滿額回贈及信用卡折上折，換季及農曆新年前入手家品最划算。",
                "/guides/seasonal-shopping", "香港節日辦年貨與開倉時間表攻略"));
        PROFILES.put("宜家", new Profile(
                "宜家家居（IKEA）定期更新 IKEA Family 會員特價家品、減價清貨專區及瑞典美食廊限定優惠。買大件傢俬前可先量度尺寸並比較門市自取與網購送貨費用。",
                "/guides/online-shopping", "香港網購免運費與家品慳錢攻略"));
        PROFILES.put("JHC 日本城", new Profile(
                "JHC 日本城分店遍佈全港，主打平價家居收納、廚具、季節日用品及小家電，門市與網店常設限定特價及現金券回贈，補購屋企日常消耗品非常方便。",
                "/guides/seasonal-shopping", "香港節日與家品掃貨時間表攻略"));
        PROFILES.put("UNIQLO", new Profile(
                "UNIQLO 每逢星期五更新「期間限定價格」服飾減價（涵蓋 HEATTECH、AIRism、羽絨及基本款 T 恤），配合感謝祭及換季清貨往往低至半價，入手基本款最著數。",
                "/guides/seasonal-shopping", "香港換季與開倉掃貨時間表攻略"));
        PROFILES.put("迪卡儂", new Profile(
                "迪卡儂（Decathlon）主打高性價比行山、跑步、露營、單車及健身裝備，換季清貨與節日快閃常有低至半價減價，並支援網購門市免費自取。",
                "/guides/online-shopping", "香港網購免運與門市自取攻略"));
        PROFILES.put("Don Don Donki", new Profile(
                "Don Don Donki（驚安之殿堂）主打日本直送零食、生鮮刺身、和牛、藥妝及生活雜貨，定期推出限定感謝價、季節日本食品節及會員 App 積分換購優惠。",
                "/guides/supermarket-tips", "超市格價 5 個習慣"));
        PROFILES.put("一田", new Profile(
                "一田（YATA）百貨及超市每年舉行兩次大型「一田購物優惠日」，平日亦常設日本食品節、每週超市特價及 YATA-Fans 會員印花換購，買生鮮糧油同廚具特別划算。",
                "/guides/seasonal-shopping", "香港節日辦年貨與開倉時間表攻略"));
        PROFILES.put("譚仔三哥", new Profile(
                "譚仔三哥米線定期推出期間限定新口味米線、下午茶超值配搭、小食加配優惠及官方 App 會員電子券，堂食或手機落單自取都常有折扣。",
                "/guides/fastfood-lunch", "香港快餐平日午市 $40 以下攻略"));
        PROFILES.put("譚仔雲南米線", new Profile(
                "譚仔雲南米線常推午市及下午茶優惠套餐、限定小食特價及會員 App 積分換領優惠券，經手機提早落單外賣自取既省排隊時間又常享專屬著數。",
                "/guides/fastfood-lunch", "香港快餐平日午市 $40 以下攻略"));
        PROFILES.put("Starbucks", new Profile(
                "Starbucks 星巴克香港不定期推出飲品買一送一、下午茶組合優惠、Starbucks Rewards 會員雙倍星星及自攜杯減價，留意官方 App 推廣隨時慳返一半咖啡錢。",
                "/guides/delivery-savings", "香港外賣自取與堂食慳錢攻略"));
        PROFILES.put("吉野家", new Profile(
                "吉野家主打日式牛肉飯、火鍋及早午茶晚超值套餐，官方 App 同社交專頁經常派發電子優惠券、一人火鍋限定折扣及外賣自取減價。",
                "/guides/fastfood-lunch", "香港快餐平日午市 $40 以下攻略"));
        PROFILES.put("HKTVmall", new Profile(
                "HKTVmall 涵蓋超市糧油、日韓零食、個人護理及大小家電，每日設有快閃團購、VIP 會員日折上折及滿額免運費，重貨配合門市自取最易湊單慳運費。",
                "/guides/online-shopping", "香港網購免運費與湊單慳錢攻略"));
        PROFILES.put("百老匯", new Profile(
                "百老匯（Broadway）主打手機數碼、相機、冷氣雪櫃及大小家電，經常推出指定信用卡簽賬回贈、現金折扣及限定贈品，買大件電器前建議同豐澤及網店一併格價。",
                "/guides/credit-card-rebate", "香港網購與家電信用卡回贈攻略"));
    }

    private MerchantProfiles() {}

    public static Profile find(String canonicalMerchant) {
        if (canonicalMerchant == null || canonicalMerchant.isBlank()) {
            return null;
        }
        return PROFILES.get(MerchantNames.canonical(canonicalMerchant));
    }
}
