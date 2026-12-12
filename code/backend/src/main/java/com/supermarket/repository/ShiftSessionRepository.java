package com.supermarket.repository;
import com.supermarket.domain.ShiftSession;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShiftSessionRepository extends JpaRepository<ShiftSession, String> {
    @EntityGraph(attributePaths = {"account", "account.employee", "account.employee.defaultWarehouse"})
    Optional<ShiftSession> findWithAccountById(String id);

    @Modifying
    @Query("update ShiftSession s set s.revoked = true where s.account.id = :accountId and s.revoked = false")
    int revokeAllForAccount(@Param("accountId") Long accountId);

    @Modifying
    @Query("delete from ShiftSession s where s.expiresAt < :now or s.revoked = true")
    int deleteExpiredOrRevoked(@Param("now") Instant now);
}
