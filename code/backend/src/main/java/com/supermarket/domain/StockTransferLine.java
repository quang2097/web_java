package com.supermarket.domain;
import jakarta.persistence.*;

@Entity @Table(name = "stock_transfer_lines", uniqueConstraints = @UniqueConstraint(columnNames = {"transfer_id", "sku_id"}))
public class StockTransferLine {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "transfer_id", nullable = false) public StockTransfer transfer;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "sku_id", nullable = false) public Sku sku;
    @Column(nullable = false) public int quantity;
}
