package com.supermarket.domain;
import jakarta.persistence.*;
import java.time.Instant;

/** Phiếu điều chuyển hàng giữa hai kho trong chuỗi. */
@Entity @Table(name = "stock_transfers")
public class StockTransfer {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 40) public String code;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "from_warehouse_id", nullable = false) public Warehouse fromWarehouse;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "to_warehouse_id", nullable = false) public Warehouse toWarehouse;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "employee_id", nullable = false) public Employee employee;
    @Column(length = 500) public String note;
    @Column(name = "created_at", nullable = false) public Instant createdAt = Instant.now();
}
