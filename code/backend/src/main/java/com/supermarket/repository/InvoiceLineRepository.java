package com.supermarket.repository;
import com.supermarket.domain.InvoiceLine;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InvoiceLineRepository extends JpaRepository<InvoiceLine, Long> {
    @EntityGraph(attributePaths = {"sku", "sku.product"})
    List<InvoiceLine> findByInvoiceIdOrderByIdAsc(Long invoiceId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from InvoiceLine l where l.invoice.id = :invoiceId")
    int deleteByInvoiceId(@Param("invoiceId") Long invoiceId);

    /** Dòng hoá đơn đã thanh toán trong khoảng thời gian (dùng cho báo cáo và dự báo). */
    @EntityGraph(attributePaths = {"sku", "sku.product", "invoice", "invoice.warehouse"})
    @Query("""
        select l from InvoiceLine l where l.invoice.status = com.supermarket.domain.Invoice.Status.PAID
        and l.invoice.paidAt >= :from and l.invoice.paidAt < :to""")
    List<InvoiceLine> findPaidBetween(@Param("from") Instant from, @Param("to") Instant to);
}
