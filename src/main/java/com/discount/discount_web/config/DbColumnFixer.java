package com.discount.discount_web.config;

import com.discount.discount_web.service.DescriptionCleaner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 🔧 一次性欄位闊度修復 (2026-10-23)
 *
 * 背景：Discount entity 嘅 description 早就標咗 @Column(length = 2000)，
 * 但 Hibernate ddl-auto=update 只會新增表/欄，永遠唔會改短咗嘅既有欄位 —
 * 線上 discounts.description 一直停喺最初建表嘅 varchar(255)，
 * 描述一過 255 字存檔就 PSQLException: value too long（2026-10-23 後台入貨實測中招）。
 *
 * 呢個 Runner 每次開機檢查 information_schema，欄位窄過目標就 ALTER 拉闊；
 * 達標就乜都唔做，冪等安全。順手檢查埋另外幾個有同樣風險嘅欄位。
 */
@Component
public class DbColumnFixer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DbColumnFixer.class);
    private final JdbcTemplate jdbcTemplate;

    public DbColumnFixer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        widenVarchar("description", 5000);
        widenVarchar("image_url", 1000);
        widenVarchar("source_url", 1000);
        widenVarchar("terms", 2000);
        widenVarchar("source_key", 500);
        widenToText("additional_images");
        backfillCreatedAt();
        normalizeLegacyMerchantAndTitles();
        cleanLegacyInternalMarkers();
    }

    private void cleanLegacyInternalMarkers() {
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT id, description FROM discounts WHERE description LIKE '%帖文發佈於%' OR description LIKE '%原帖於%'");
            int cleanedCount = 0;
            for (Map<String, Object> row : rows) {
                Object id = row.get("id");
                String desc = row.get("description") == null ? null : String.valueOf(row.get("description"));
                String cleaned = DescriptionCleaner.stripInternalMarkers(desc);
                if (cleaned != null && !cleaned.equals(desc)) {
                    jdbcTemplate.update("UPDATE discounts SET description = ? WHERE id = ?", cleaned, id);
                    cleanedCount++;
                }
            }
            if (cleanedCount > 0) {
                log.info("已自動清理 {} 筆舊優惠描述內嘅「帖文發佈於」內部標記", cleanedCount);
            }
        } catch (Exception e) {
            log.warn("清理舊優惠內部標記失敗: {}", e.getMessage());
        }
    }

    private void normalizeLegacyMerchantAndTitles() {
        try {
            int titles = jdbcTemplate.update(
                    "UPDATE discounts SET title = REPLACE(REPLACE(title, 'JHC 真好城', 'JHC 日本城'), 'JHC真好城', 'JHC 日本城') " +
                    "WHERE title LIKE '%JHC真好城%' OR title LIKE '%JHC 真好城%'");
            int jhcMerchants = jdbcTemplate.update(
                    "UPDATE discounts SET merchant = 'JHC 日本城' " +
                    "WHERE merchant IN ('JHC', 'JHC 真好城', 'JHC真好城', 'JHC日本城', '日本城')");
            int fortressMerchants = jdbcTemplate.update(
                    "UPDATE discounts SET merchant = '豐澤' WHERE merchant = '豐澤官方Facebook'");
            int circleKMerchants = jdbcTemplate.update(
                    "UPDATE discounts SET merchant = 'OK便利店' WHERE merchant IN ('Circle K', 'Circle K Hong Kong')");
            int pnsMerchants = jdbcTemplate.update(
                    "UPDATE discounts SET merchant = '百佳' WHERE merchant IN ('香港百佳超級市場', 'PARKnSHOP', '百佳 PARKnSHOP', '百佳 ParknShop')");
            if (titles > 0 || jhcMerchants > 0 || fortressMerchants > 0 || circleKMerchants > 0 || pnsMerchants > 0) {
                log.info("已正規化舊商戶資料：標題 {} 筆、JHC {} 筆、豐澤 {} 筆、OK便利店 {} 筆、百佳 {} 筆",
                        titles, jhcMerchants, fortressMerchants, circleKMerchants, pnsMerchants);
            }
        } catch (Exception e) {
            log.warn("正規化舊商戶標題/名稱失敗: {}", e.getMessage());
        }
    }

    private void backfillCreatedAt() {
        try {
            int updated = jdbcTemplate.update(
                    "UPDATE discounts SET created_at = COALESCE(scraped_at, CURRENT_TIMESTAMP) WHERE created_at IS NULL");
            if (updated > 0) {
                log.info("discounts.created_at 已自動回填 {} 筆舊紀錄", updated);
            }
        } catch (Exception e) {
            log.warn("discounts.created_at 回填失敗: {}", e.getMessage());
        }
    }

    private void widenVarchar(String column, int targetLength) {
        try {
            Integer len = jdbcTemplate.queryForObject(
                    "SELECT character_maximum_length FROM information_schema.columns " +
                    "WHERE table_schema = current_schema() AND table_name = 'discounts' AND column_name = ?",
                    Integer.class,
                    column);
            if (len != null && len < targetLength) {
                jdbcTemplate.execute("ALTER TABLE discounts ALTER COLUMN " + column +
                        " TYPE varchar(" + targetLength + ")");
                log.info("discounts.{} 已由 varchar({}) 擴闊到 varchar({})", column, len, targetLength);
            }
        } catch (Exception e) {
            log.debug("discounts.{} 欄位檢查/擴闊略過: {}", column, e.getMessage());
        }
    }

    private void widenToText(String column) {
        try {
            String dataType = jdbcTemplate.queryForObject(
                    "SELECT data_type FROM information_schema.columns " +
                    "WHERE table_schema = current_schema() AND table_name = 'discounts' AND column_name = ?",
                    String.class,
                    column);
            if (dataType != null && !"text".equals(dataType)) {
                jdbcTemplate.execute("ALTER TABLE discounts ALTER COLUMN " + column + " TYPE TEXT");
                log.info("discounts.{} 已由 {} 改為 TEXT", column, dataType);
            }
        } catch (Exception e) {
            log.debug("discounts.{} 欄位檢查/擴闊略過: {}", column, e.getMessage());
        }
    }
}
