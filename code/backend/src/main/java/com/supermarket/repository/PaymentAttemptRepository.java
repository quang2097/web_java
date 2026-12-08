package com.supermarket.repository;
import com.supermarket.domain.PaymentAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, Long> {}
