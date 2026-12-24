package com.discount.discount_web.repository;

import com.discount.discount_web.model.Discount;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public interface DiscountRepository extends JpaRepository<Discount, Long> {

    // 🌐 前台分頁與分類查詢（統一傳入香港時間 today，避免 PostgreSQL/H2 UTC 慢 8 個鐘）
    @Query("SELECT d FROM Discount d WHERE (d.status IS NULL OR d.status = 'PUBLISHED') AND (d.endDate IS NULL OR d.endDate >= :today) ORDER BY d.id DESC")
    Page<Discount> findAllActiveByOrderByIdDesc(@Param("today") LocalDate today, Pageable pageable);

    default Page<Discount> findAllByOrderByIdDesc(Pageable pageable) {
        return findAllActiveByOrderByIdDesc(Discount.todayHk(), pageable);
    }

    @Query("SELECT d FROM Discount d WHERE d.category = :category AND (d.status IS NULL OR d.status = 'PUBLISHED') AND (d.endDate IS NULL OR d.endDate >= :today) ORDER BY d.id DESC")
    Page<Discount> findActiveByCategoryOrderByIdDesc(@Param("category") String category, @Param("today") LocalDate today, Pageable pageable);

    default Page<Discount> findByCategoryOrderByIdDesc(String category, Pageable pageable) {
        return findActiveByCategoryOrderByIdDesc(category, Discount.todayHk(), pageable);
    }

    // 🚀 後台管理列表查詢
    List<Discount> findAllByOrderByIdDesc();

    // 🤖 自動入貨：去重 + 待審清單
    boolean existsBySourceKey(String sourceKey);
    List<Discount> findByStatusOrderByScrapedAtDesc(String status);
    long countByStatus(String status);

    @Query("SELECT COUNT(d) FROM Discount d WHERE (d.status IS NULL OR d.status = 'PUBLISHED') AND (d.endDate IS NULL OR d.endDate >= :today)")
    long countActivePublished(@Param("today") LocalDate today);

    default long countActivePublished() {
        return countActivePublished(Discount.todayHk());
    }

    @Query("SELECT d FROM Discount d WHERE (d.status IS NULL OR d.status = 'PUBLISHED') AND d.endDate IS NULL AND d.createdAt IS NOT NULL AND d.createdAt < :cutoff")
    List<Discount> findStaleDatelessPublished(@Param("cutoff") LocalDateTime cutoff);

    // 🧹 後台一鍵清理已過期優惠（統一以香港時間 today 判斷）
    @Query("SELECT d FROM Discount d WHERE d.endDate IS NOT NULL AND d.endDate < :today")
    List<Discount> findExpired(@Param("today") LocalDate today);

    @Query("SELECT d FROM Discount d WHERE d.endDate IS NOT NULL AND d.endDate < :cutoff")
    List<Discount> findExpiredBefore(@Param("cutoff") LocalDate cutoff);

    default List<Discount> findExpired() {
        return findExpired(Discount.todayHk());
    }

    @Modifying
    @Transactional
    @Query("DELETE FROM Discount d WHERE d.endDate IS NOT NULL AND d.endDate < :today")
    int deleteExpired(@Param("today") LocalDate today);

    default int deleteExpired() {
        return deleteExpired(Discount.todayHk());
    }

    // ⚡ 極速更新 ViewCount (直接喺 DB 層面 +1)
    @Modifying
    @Transactional
    @Query("UPDATE Discount d SET d.viewCount = d.viewCount + 1 WHERE d.id = :id")
    void incrementViewCount(@Param("id") Long id);

    // 🔥 最熱排序：瀏覽量高到低，同分就新到舊 (前台已發佈 + 未過期)
    @Query("SELECT d FROM Discount d WHERE (d.status IS NULL OR d.status = 'PUBLISHED') AND (d.endDate IS NULL OR d.endDate >= :today) ORDER BY d.viewCount DESC, d.id DESC")
    Page<Discount> findAllActiveByOrderByViewCountDesc(@Param("today") LocalDate today, Pageable pageable);

    default Page<Discount> findAllByOrderByViewCountDesc(Pageable pageable) {
        return findAllActiveByOrderByViewCountDesc(Discount.todayHk(), pageable);
    }

    @Query("SELECT d FROM Discount d WHERE d.category = :category AND (d.status IS NULL OR d.status = 'PUBLISHED') AND (d.endDate IS NULL OR d.endDate >= :today) ORDER BY d.viewCount DESC, d.id DESC")
    Page<Discount> findActiveByCategoryOrderByViewCountDesc(@Param("category") String category, @Param("today") LocalDate today, Pageable pageable);

    default Page<Discount> findByCategoryOrderByViewCountDesc(String category, Pageable pageable) {
        return findActiveByCategoryOrderByViewCountDesc(category, Discount.todayHk(), pageable);
    }

    // 🏪 商戶一覽：前台可見嘅全部優惠 (controller 再按商戶歸納計數；量大時改 distinct 查詢)
    @Query("SELECT d FROM Discount d WHERE (d.status IS NULL OR d.status = 'PUBLISHED') AND (d.endDate IS NULL OR d.endDate >= :today) ORDER BY d.id DESC")
    List<Discount> findAllPublished(@Param("today") LocalDate today);

    default List<Discount> findAllPublished() {
        return findAllPublished(Discount.todayHk());
    }

    // 🌟 效能優化核心：由 PostgreSQL 直接隨機抽 3 個其他優惠，唔使 Load 爆 Java RAM
    @Query(value = "SELECT * FROM discounts WHERE id != :currentId AND (status IS NULL OR status = 'PUBLISHED') AND (end_date IS NULL OR end_date >= :today) ORDER BY RANDOM() LIMIT 3", nativeQuery = true)
    List<Discount> findRandomRelatedDiscounts(@Param("currentId") Long currentId, @Param("today") LocalDate today);

    default List<Discount> findRandomRelatedDiscounts(Long currentId) {
        return findRandomRelatedDiscounts(currentId, Discount.todayHk());
    }
}
