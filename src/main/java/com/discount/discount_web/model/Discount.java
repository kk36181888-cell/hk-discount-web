package com.discount.discount_web.model;

import com.discount.discount_web.service.MerchantNames;
import jakarta.persistence.*;
import org.hibernate.annotations.ColumnDefault;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

@Entity
@Table(
    name = "discounts",
    indexes = {
        @Index(name = "idx_discounts_status_end_date", columnList = "status, end_date"),
        @Index(name = "idx_discounts_category", columnList = "category")
    }
)
public class Discount {

    /** 統一以香港時間判斷優惠係咪過期／仲剩幾多日，避免 Render/Supabase (UTC) 慢 8 個鐘。 */
    public static final ZoneId HK_ZONE = ZoneId.of("Asia/Hong_Kong");

    public static LocalDate todayHk() {
        return LocalDate.now(HK_ZONE);
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String title;
    
    // ⚠️ 線上舊表欄位曾停喺 varchar(255) (ddl-auto=update 唔會改既有欄位闊度)，
    //    由 DbColumnFixer 喺開機時 ALTER 拉闊到 5000，呢度同步返避免新裝環境唔一致。
    @Column(length = 5000)
    private String description;

    @Column(length = 1000)
    private String imageUrl;

    private String promoPeriod;

    // 📅 優惠結束日期 (俾系統判斷過期/計剩餘日數用；promoPeriod 繼續做顯示文字)
    // 冇填 = 長期/未知，前台照常顯示，唔會被當過期
    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private LocalDate endDate;

    private String category;

    // 🌟 全新升級：額外圖片網址 (支援多張，用換行符號隔開)
    @Column(columnDefinition = "TEXT")
    private String additionalImages;

    // 🚀 BI 數據收集：瀏覽量
    @ColumnDefault("0")
    private int viewCount = 0;

    // 🤖 自動入貨欄位 (2026-10-23 爬蟲 v1)：狀態 PUBLISHED=公開 / PENDING=待審草稿
    //    columnDefinition 帶 default，現有資料加欄時會自動填 PUBLISHED，唔會突然消失
    //    ⚠️ 2026-11-13 修復：呢度唔可以寫死 = "PUBLISHED"。Spring 表單綁定用 new Discount()
    //    做底，寫死咗 getStatus() 就永遠唔會係 null，搞到 PageController.saveOrUpdateDiscount
    //    入面「status == null 就保留舊值」兩段判斷變死 code；編輯表單漏咗 status 參數嗰陣，
    //    PENDING 草稿會靜默存成 PUBLISHED（2026-10-28、2026-11-10 226/227 實測中招）。
    //    唔填 initializer，null 先至行得通：新 deal 冇 status 嗰陣由 saveOrUpdateDiscount 預設
    //    PUBLISHED，編輯漏咗嗰陣保留舊值。DB column default 'PUBLISHED' 唔受影響。
    @Column(length = 20)
    @ColumnDefault("'PUBLISHED'")
    private String status;

    // 來源顯示名 (例：惠康官方網店)；人手入嘅優惠可留空
    private String sourceName;

    // 官方來源頁連結 (詳情頁標示 + 查核用)
    @Column(length = 1000)
    private String sourceUrl;

    // 🏪 商戶名 (例：惠康/百佳；後台填寫，商戶專頁用)
    private String merchant;

    // 📜 條款撮要 (後台填寫，詳情頁「資料來源及條款撮要」區顯示)
    @Column(length = 2000)
    private String terms;

    // 去重鍵 (例：wellcome:/d/abc123.html)，unique 保證同一活動唔會重複入貨
    @Column(unique = true, length = 500)
    private String sourceKey;

    // 抓取時間 (人手入嘅為 null)
    private LocalDateTime scrapedAt;

    // 📅 建立／上次重新上架時間（用於「無結束日期滿 45 日自動退回待審」規則）
    private LocalDateTime createdAt;

    @PrePersist
    void ensureCreatedAt() {
        if (this.createdAt == null) {
            this.createdAt = this.scrapedAt != null ? this.scrapedAt : LocalDateTime.now(HK_ZONE);
        }
    }

    // Getters and Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }

    public String getPromoPeriod() { return promoPeriod; }
    public void setPromoPeriod(String promoPeriod) { this.promoPeriod = promoPeriod; }

    public LocalDate getEndDate() { return endDate; }
    public void setEndDate(LocalDate endDate) { this.endDate = endDate; }

    // ⏰ 係咪已經過期 (冇結束日期 = 未過期)
    @Transient
    public boolean isExpired() {
        return endDate != null && endDate.isBefore(todayHk());
    }

    // ⏰ 距離結束仲剩幾多日 (今日完 = 0；冇結束日期/已過期 = null)
    @Transient
    public Long getDaysRemaining() {
        if (endDate == null || isExpired()) { return null; }
        return ChronoUnit.DAYS.between(todayHk(), endDate);
    }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    // 🌟 額外圖片嘅 Getter 同 Setter (就係爭咗呢兩行搞到 Error！)
    public String getAdditionalImages() { return additionalImages; }
    public void setAdditionalImages(String additionalImages) { this.additionalImages = additionalImages; }

    // 🚀 瀏覽量嘅 Getter 同 Setter
    public int getViewCount() { return viewCount; }
    public void setViewCount(int viewCount) { this.viewCount = viewCount; }

    // 🤖 自動入貨欄位 Getter / Setter
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getSourceName() { return sourceName; }
    public void setSourceName(String sourceName) { this.sourceName = sourceName; }

    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }

    public String getMerchant() { return merchant; }
    public void setMerchant(String merchant) { this.merchant = merchant; }

    public String getTerms() { return terms; }
    public void setTerms(String terms) { this.terms = terms; }

    // 🏪 商戶顯示名：後台 merchant 欄優先；舊資料冇填就由標題關鍵字推斷；再冇就用來源名
    @Transient
    public String getMerchantDisplay() {
        if (merchant != null && !merchant.trim().isEmpty()) { return MerchantNames.canonical(merchant.trim()); }
        if (title != null) {
            if (title.contains("惠康")) { return "惠康"; }
            if (title.contains("百佳")) { return "百佳"; }
            if (title.contains("759")) { return "759阿信屋"; }
            if (title.contains("萬寧")) { return "萬寧"; }
            if (title.contains("屈臣氏")) { return "屈臣氏"; }
            if (title.contains("AEON")) { return "AEON"; }
            if (title.contains("Donki") || title.contains("驚安")) { return "Don Don Donki"; }
            if (title.contains("麥當勞") || title.contains("McDonald")) { return "麥當勞"; }
            if (title.contains("KFC") || title.contains("肯德基")) { return "KFC"; }
            if (title.contains("大家樂")) { return "大家樂"; }
            if (title.contains("大快活")) { return "大快活"; }
            if (title.contains("必勝客") || title.contains("Pizza Hut")) { return "必勝客"; }
            if (title.contains("優品360")) { return "優品360"; }
            if (title.contains("OK便利店") || title.contains("Circle K")) { return "OK便利店"; }
            if (title.contains("7-Eleven") || title.contains("7-11")) { return "7-Eleven"; }
            if (title.contains("豐澤") || title.contains("Fortress")) { return "豐澤"; }
            if (title.contains("實惠") || title.contains("Pricerite")) { return "實惠"; }
            if (title.contains("宜家") || title.contains("IKEA")) { return "宜家"; }
            if (title.contains("JHC") || title.contains("日本城")) { return "JHC 日本城"; }
            if (title.contains("迪卡儂") || title.contains("Decathlon")) { return "迪卡儂"; }
            if (title.contains("美心 MX") || title.contains("美心MX") || title.contains("Maxim's MX")) { return "美心 MX"; }
            if (title.contains("UNIQLO") || title.contains("優衣庫")) { return "UNIQLO"; }
            if (title.contains("一田") || title.contains("YATA")) { return "一田"; }
            if (title.contains("譚仔三哥") || title.contains("SamGor")) { return "譚仔三哥"; }
            if (title.contains("譚仔")) { return "譚仔雲南米線"; }
            if (title.contains("Starbucks") || title.contains("星巴克")) { return "Starbucks"; }
            if (title.contains("吉野家") || title.contains("Yoshinoya")) { return "吉野家"; }
            if (title.contains("HKTVmall") || title.contains("HKTV mall")) { return "HKTVmall"; }
            if (title.contains("百老匯") || title.contains("Broadway")) { return "百老匯"; }
        }
        if (sourceName != null && !sourceName.trim().isEmpty()) { return MerchantNames.canonical(sourceName.trim()); }
        return null;
    }

    // 🖼️ Cloudinary 自動 WebP／壓縮尺寸轉換（非 Cloudinary 網址原樣返回，避免破壞外部連結或測試）
    public static String optimizeCloudinaryUrl(String url, String transform) {
        if (url == null || url.isBlank() || transform == null || transform.isBlank()) {
            return url;
        }
        String trimmed = url.trim();
        if (!trimmed.contains("res.cloudinary.com") || !trimmed.contains("/image/upload/")) {
            return trimmed;
        }
        if (trimmed.contains("/image/upload/f_auto")) {
            return trimmed;
        }
        return trimmed.replaceFirst("/image/upload/", "/image/upload/" + transform + "/");
    }

    @Transient
    public String getCardImageUrl() {
        return optimizeCloudinaryUrl(this.imageUrl, "f_auto,q_auto,w_600,c_limit");
    }

    @Transient
    public String getDetailImageUrl() {
        return optimizeCloudinaryUrl(this.imageUrl, "f_auto,q_auto,w_1200,c_limit");
    }

    public String getSourceKey() { return sourceKey; }
    public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }

    public LocalDateTime getScrapedAt() { return scrapedAt; }
    public void setScrapedAt(LocalDateTime scrapedAt) { this.scrapedAt = scrapedAt; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    // 📅 前台顯示用「更新／上架日期」：優先 createdAt，其次 scrapedAt
    @Transient
    public LocalDate getUpdatedDate() {
        LocalDateTime ts = this.createdAt != null ? this.createdAt : this.scrapedAt;
        return ts != null ? ts.toLocalDate() : null;
    }

    // 係咪公開中 (status 未填當公開，雙重保險配合 DB default)
    @Transient
    public boolean isPublished() {
        return status == null || "PUBLISHED".equals(status);
    }
}