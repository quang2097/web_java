package com.supermarket.domain;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

/** Ca làm việc của thu ngân tại một cửa hàng, dùng để kiểm quỹ khi kết ca. */
@Entity @Table(name = "pos_shifts")
public class PosShift {
    public enum Status { OPEN, CLOSED }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 40) public String code;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "employee_id", nullable = false) public Employee employee;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "warehouse_id", nullable = false) public Warehouse warehouse;
    @Column(name = "opening_cash", nullable = false, precision = 19, scale = 2) public BigDecimal openingCash = BigDecimal.ZERO;
    @Column(name = "cash_sales", nullable = false, precision = 19, scale = 2) public BigDecimal cashSales = BigDecimal.ZERO;
    @Column(name = "transfer_sales", nullable = false, precision = 19, scale = 2) public BigDecimal transferSales = BigDecimal.ZERO;
    @Column(name = "expected_cash", nullable = false, precision = 19, scale = 2) public BigDecimal expectedCash = BigDecimal.ZERO;
    @Column(name = "closing_cash_actual", precision = 19, scale = 2) public BigDecimal closingCashActual;
    @Column(name = "cash_difference", precision = 19, scale = 2) public BigDecimal cashDifference;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) public Status status = Status.OPEN;
    @Column(length = 500) public String note;
    @Column(name = "opened_at", nullable = false) public Instant openedAt = Instant.now();
    @Column(name = "closed_at") public Instant closedAt;
}
