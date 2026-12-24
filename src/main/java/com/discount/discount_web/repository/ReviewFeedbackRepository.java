package com.discount.discount_web.repository;

import com.discount.discount_web.model.ReviewFeedback;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ReviewFeedbackRepository extends JpaRepository<ReviewFeedback, Long> {
    List<ReviewFeedback> findByResolvedFalseOrderByIdDesc();
    List<ReviewFeedback> findAllByOrderByResolvedAscIdDesc();
    long countByResolvedFalse();
}
