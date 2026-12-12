package com.supermarket.repository;
import com.supermarket.domain.PaymentAttempt;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, Long> {
    @EntityGraph(attributePaths = {"invoice", "invoice.employee", "invoice.customer", "invoice.warehouse", "invoice.shift"})
    Optional<PaymentAttempt> findWithInvoiceByMerchantOrderRef(String merchantOrderRef);

    List<PaymentAttempt> findByInvoiceIdOrderByIdDesc(Long invoiceId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update PaymentAttempt a set a.status = com.supermarket.domain.PaymentAttempt.Status.CANCELLED
        where a.invoice.id = :invoiceId and a.status = com.supermarket.domain.PaymentAttempt.Status.PENDING""")
    int cancelPendingForInvoice(@Param("invoiceId") Long invoiceId);
}
