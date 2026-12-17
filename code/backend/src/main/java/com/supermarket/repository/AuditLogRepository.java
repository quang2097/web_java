package com.supermarket.repository;
import com.supermarket.domain.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    /** Bộ lọc rỗng ("") nghĩa là không lọc; tránh tham số null mà PostgreSQL không suy ra được kiểu. */
    @Query("select a from AuditLog a where (:actor = '' or a.actorAccount = :actor) "
            + "and (:action = '' or a.actionType = :action) order by a.createdAt desc, a.id desc")
    Page<AuditLog> search(@Param("actor") String actor, @Param("action") String action, Pageable page);
}
