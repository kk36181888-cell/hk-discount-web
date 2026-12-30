package com.discount.discount_web.service;

import java.util.regex.Pattern;

/**
 * 🧹 公開描述內部標記清洗器：
 * 移除早期自動入貨殘留於公開描述內嘅「帖文發佈於 YYYY-MM-DD」等內部備忘標記，
 * 避免對訪客或搜尋引擎露出內部系統註記，同時保留正常優惠正文。
 */
public final class DescriptionCleaner {

    private static final Pattern PAREN_POSTED_DATE = Pattern.compile(
            "[（(]\\s*(?:(?:帖文發佈於|原帖於)\\s*\\d{4}[-/年]\\d{1,2}[-/月]\\d{1,2}[^）)]*|\\d{4}[-/年]\\d{1,2}[-/月]\\d{1,2}日?\\s*原帖[^）)]*)[）)]\\s*");
    private static final Pattern INLINE_POSTED_DATE = Pattern.compile(
            "(?:<br\\s*/?>|\\s)*(?:帖文發佈於|原帖於)\\s*\\d{4}[-/年]\\d{1,2}[-/月]\\d{1,2}日?\\s*(?:發佈)?[。.,，\\s]*");
    private static final Pattern EMPTY_PARAGRAPH = Pattern.compile(
            "<p>\\s*(?:&nbsp;|<br\\s*/?>|\\s)*</p>");

    private DescriptionCleaner() {}

    public static String stripInternalMarkers(String html) {
        if (html == null || html.isBlank()
                || (!html.contains("帖文發佈於") && !html.contains("原帖於") && !html.contains("原帖"))) {
            return html;
        }
        String cleaned = PAREN_POSTED_DATE.matcher(html).replaceAll("");
        cleaned = INLINE_POSTED_DATE.matcher(cleaned).replaceAll("");
        cleaned = EMPTY_PARAGRAPH.matcher(cleaned).replaceAll("");
        return cleaned.trim();
    }
}
