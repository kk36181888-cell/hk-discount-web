package com.discount.discount_web.repository;

import com.discount.discount_web.model.LoginAttemptRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LoginAttemptRepository extends JpaRepository<LoginAttemptRecord, String> {
}
