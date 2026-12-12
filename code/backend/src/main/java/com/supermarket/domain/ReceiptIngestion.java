package com.supermarket.domain;
import jakarta.persistence.*;
import java.time.Instant;

/** Phiếu giao hàng do AI tự đọc từ thư mục incoming-receipts/, chờ Quản lý duyệt thành phiếu nhập thật. */
@Entity @Table(name = "receipt_ingestions")
public class ReceiptIngestion {
    public enum Status { PROCESSING, DRAFT, APPROVED, REJECTED, FAILED }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "file_name", nullable = false, length = 255) public String fileName;
    @Column(name = "file_sha256", nullable = false, unique = true, length = 64) public String fileSha256;
    @Column(name = "stored_path", nullable = false, length = 500) public String storedPath;
    @Column(name = "supplier_name_raw", length = 200) public String supplierNameRaw;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "matched_supplier_id") public Supplier matchedSupplier;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "target_warehouse_id") public Warehouse targetWarehouse;
    @Column(name = "engine_used", nullable = false, length = 40) public String engineUsed;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) public Status status = Status.PROCESSING;
    @Column(name = "warning_summary", length = 1000) public String warningSummary;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "approved_receipt_id") public ImportReceipt approvedReceipt;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "handled_by") public Account handledBy;
    @Column(name = "created_at", nullable = false) public Instant createdAt = Instant.now();
    @Column(name = "handled_at") public Instant handledAt;
}
