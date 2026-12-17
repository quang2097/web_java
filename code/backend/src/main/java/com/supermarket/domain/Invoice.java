package com.supermarket.domain;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity @Table(name = "invoices")
public class Invoice {
    public enum Status { DRAFT, PAID, CANCELLED }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "employee_id", nullable = false) public Employee employee;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "customer_id") public Customer customer;
    @Column(name = "created_at", nullable = false) public Instant createdAt = Instant.now();
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) public Status status = Status.DRAFT;
    @Column(nullable = false, precision = 19, scale = 2) public BigDecimal total = BigDecimal.ZERO;
    @Column(name = "paid_at") public Instant paidAt;
    /** Kho/cửa hàng bán (suy ra theo 3 lớp: ca đang mở, kho trực thuộc, kho RETAIL đầu tiên). */
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "warehouse_id") public Warehouse warehouse;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "shift_id") public PosShift shift;
    @Column(nullable = false, precision = 19, scale = 2) public BigDecimal subtotal = BigDecimal.ZERO;
    @Column(name = "discount_percent", nullable = false) public int discountPercent;
    @Column(name = "discount_amount", nullable = false, precision = 19, scale = 2) public BigDecimal discountAmount = BigDecimal.ZERO;
    @Column(name = "points_redeemed", nullable = false) public int pointsRedeemed;
    @Column(name = "points_earned", nullable = false) public int pointsEarned;
    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 2) public BigDecimal vatAmount = BigDecimal.ZERO;
    @Version public long version;
}
