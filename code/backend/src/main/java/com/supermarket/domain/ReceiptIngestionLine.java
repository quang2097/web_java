package com.supermarket.domain;
import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity @Table(name = "receipt_ingestion_lines")
public class ReceiptIngestionLine {
    public enum Confidence { HIGH, LOW }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "ingestion_id", nullable = false) public ReceiptIngestion ingestion;
    @Column(name = "raw_name", nullable = false, length = 255) public String rawName;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "matched_sku_id") public Sku matchedSku;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16) public Confidence confidence = Confidence.LOW;
    @Column(nullable = false) public int quantity;
    @Column(name = "unit_cost", nullable = false, precision = 19, scale = 2) public BigDecimal unitCost;
    @Column(name = "prev_unit_cost", precision = 19, scale = 2) public BigDecimal prevUnitCost;
    @Column(name = "line_warning", length = 300) public String lineWarning;
}
