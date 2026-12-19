package com.discount.discount_web.service;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import com.discount.discount_web.model.Discount;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class CloudinaryService {

    private static final Logger log = LoggerFactory.getLogger(CloudinaryService.class);
    private static final Pattern CLOUDINARY_PUBLIC_ID = Pattern.compile(
            "res\\.cloudinary\\.com/[^/]+/image/upload/(?:[^/]+/)*?(?:v\\d+/)?(daybuy_discounts/[^?#]+?)(?:\\.[a-zA-Z0-9]+)?(?:[?#].*)?$");

    // 唔再用 default_cloud / default_key / default_secret 做 fallback：
    // 未設定環境變數嗰陣，舊版會攞住假憑證去 upload 先失敗，難追蹤。
    // 而家缺設定就喺 upload 嗰陣即刻講清楚，唔影響 App 開機同睇頁（睇頁唔使 Cloudinary）。
    @Value("${cloudinary.cloud-name:}")
    private String cloudName;

    @Value("${cloudinary.api-key:}")
    private String apiKey;

    @Value("${cloudinary.api-secret:}")
    private String apiSecret;

    private Cloudinary cloudinary;

    @PostConstruct
    public void init() {
        if (isConfigured()) {
            cloudinary = new Cloudinary(ObjectUtils.asMap(
                    "cloud_name", cloudName,
                    "api_key", apiKey,
                    "api_secret", apiSecret,
                    "secure", true
            ));
        }
    }

    public boolean isConfigured() {
        return cloudName != null && !cloudName.isBlank()
                && apiKey != null && !apiKey.isBlank()
                && apiSecret != null && !apiSecret.isBlank();
    }

    private void requireConfigured() {
        if (cloudinary == null) {
            throw new IllegalStateException(
                    "Cloudinary is not configured: set cloudinary.cloud-name, cloudinary.api-key and cloudinary.api-secret (Render environment variables)");
        }
    }

    public String uploadImage(MultipartFile file) throws IOException {
        requireConfigured();
        if (file == null || file.isEmpty()) {
            return null;
        }
        Map<?, ?> uploadResult = cloudinary.uploader().upload(
                file.getBytes(),
                ObjectUtils.asMap("folder", "daybuy_discounts")
        );
        return uploadResult.get("secure_url").toString();
    }

    // 🤖 自動入貨用：將外部圖片網址轉存入 Cloudinary (Cloudinary 會自己去抓原圖)
    //    失敗會 throw，呼叫方要 catch 住並決定用返原網址定丟棄
    public String uploadImageFromUrl(String imageUrl) throws IOException {
        requireConfigured();
        if (imageUrl == null || imageUrl.isBlank()) {
            return null;
        }
        Map<?, ?> uploadResult = cloudinary.uploader().upload(
                imageUrl,
                ObjectUtils.asMap("folder", "daybuy_discounts")
        );
        Object secureUrl = uploadResult.get("secure_url");
        return secureUrl != null ? secureUrl.toString() : null;
    }

    /** 從 Cloudinary 網址抽出 daybuy_discounts/... public_id；非本站圖床連結返 null。 */
    public static String extractPublicId(String imageUrl) {
        if (imageUrl == null || imageUrl.isBlank()) {
            return null;
        }
        Matcher m = CLOUDINARY_PUBLIC_ID.matcher(imageUrl.trim());
        return m.find() ? m.group(1) : null;
    }

    /** 刪除單張 Cloudinary 圖片（失敗只記 log，唔阻斷主流程）。 */
    public void deleteImageByUrl(String imageUrl) {
        if (cloudinary == null) {
            return;
        }
        String publicId = extractPublicId(imageUrl);
        if (publicId == null) {
            return;
        }
        try {
            cloudinary.uploader().destroy(publicId, ObjectUtils.emptyMap());
        } catch (Exception e) {
            log.warn("刪除 Cloudinary 圖片失敗 ({}): {}", publicId, e.getMessage());
        }
    }

    /** 非同步清理一或多筆優惠嘅 Cloudinary 封面與附圖，避免孤兒圖累積兼唔拖慢後台刪除。 */
    public void deleteDiscountImagesAsync(List<Discount> discounts) {
        if (cloudinary == null || discounts == null || discounts.isEmpty()) {
            return;
        }
        List<String> urls = new ArrayList<>();
        for (Discount d : discounts) {
            if (d == null) {
                continue;
            }
            if (d.getImageUrl() != null && !d.getImageUrl().isBlank()) {
                urls.add(d.getImageUrl().trim());
            }
            if (d.getAdditionalImages() != null && !d.getAdditionalImages().isBlank()) {
                for (String line : d.getAdditionalImages().split("\\r?\\n")) {
                    if (!line.isBlank()) {
                        urls.add(line.trim());
                    }
                }
            }
        }
        if (urls.isEmpty()) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            for (String url : urls) {
                deleteImageByUrl(url);
            }
        });
    }
}