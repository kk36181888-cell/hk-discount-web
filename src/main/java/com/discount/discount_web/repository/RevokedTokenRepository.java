package com.discount.discount_web.repository;

import com.discount.discount_web.model.RevokedToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

public interface RevokedTokenRepository extends JpaRepository<RevokedToken, String> {
    @Transactional
    void deleteByExpiresAtLessThanEqual(long now);
}
