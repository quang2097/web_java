package com.supermarket.domain;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

/** Lượt chờ thanh toán QR động; khi webhook xác nhận mới ghi vào payments và chuyển hóa đơn sang PAID. */
@Entity @Table(name = "payment_attempts")
public class PaymentAttempt {
    public enum Status { PENDING, PAID, CANCELLED, EXPIRED }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "merchant_order_ref", nullable = false, unique = true, length = 64) public String merchantOrderRef;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "invoice_id", nullable = false) public Invoice invoice;
    @Column(nullable = false, length = 32) public String provider;
    @Column(nullable = false, precision = 19, scale = 2) public BigDecimal amount;
    @Column(name = "qr_payload", nullable = false, length = 2000) public String qrPayload;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) public Status status = Status.PENDING;
    @Column(name = "created_at", nullable = false) public Instant createdAt = Instant.now();
    @Column(name = "paid_at") public Instant paidAt;
    @Version public long version;
}
