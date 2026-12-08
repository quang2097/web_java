package com.supermarket.domain;
import jakarta.persistence.*;
import java.time.Instant;

/** Lịch sử thao tác nhạy cảm. Chỉ thêm mới, không sửa, không xóa. */
@Entity @Table(name = "audit_logs")
public class AuditLog {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "actor_account", nullable = false, length = 64) public String actorAccount;
    @Column(name = "action_type", nullable = false, length = 40) public String actionType;
    @Column(name = "target_type", nullable = false, length = 40) public String targetType;
    @Column(name = "target_ref", length = 100) public String targetRef;
    @Column(nullable = false, length = 1000) public String summary;
    @Column(name = "created_at", nullable = false) public Instant createdAt = Instant.now();
}
