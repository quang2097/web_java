package com.supermarket.domain;
import jakarta.persistence.*;
import java.time.Instant;

/** Mã OTP 6 số gửi qua email để tự đặt lại mật khẩu. Chỉ lưu BCrypt của mã. */
@Entity @Table(name = "password_otps")
public class PasswordOtp {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "account_id", nullable = false) public Account account;
    @Column(name = "otp_hash", nullable = false, length = 100) public String otpHash;
    @Column(nullable = false) public int attempts;
    @Column(name = "expires_at", nullable = false) public Instant expiresAt;
    @Column(name = "used_at") public Instant usedAt;
    @Column(name = "created_at", nullable = false) public Instant createdAt = Instant.now();
}
