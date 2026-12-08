package com.supermarket.domain;
import jakarta.persistence.*;
import java.time.Instant;

/** Phiên ca 12 giờ đứng sau cookie HttpOnly MC_SHIFT. Chỉ lưu SHA-256 của phần bí mật. */
@Entity @Table(name = "shift_sessions")
public class ShiftSession {
    @Id @Column(length = 36) public String id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "account_id", nullable = false) public Account account;
    @Column(name = "token_hash", nullable = false, length = 100) public String tokenHash;
    /** accounts.version tại lúc đăng nhập; lệch (đổi mật khẩu, đổi quyền, khóa) thì phiên hết hiệu lực. */
    @Column(name = "account_version", nullable = false) public long accountVersion;
    @Column(name = "created_at", nullable = false) public Instant createdAt = Instant.now();
    @Column(name = "expires_at", nullable = false) public Instant expiresAt;
    @Column(nullable = false) public boolean revoked;
}
