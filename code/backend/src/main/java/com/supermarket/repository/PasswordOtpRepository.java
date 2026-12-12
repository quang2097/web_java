package com.supermarket.repository;
import com.supermarket.domain.PasswordOtp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PasswordOtpRepository extends JpaRepository<PasswordOtp, Long> {
    Optional<PasswordOtp> findFirstByAccountIdOrderByCreatedAtDesc(Long accountId);

    @Modifying
    @Query("delete from PasswordOtp o where o.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") Instant before);
}
