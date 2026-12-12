package com.supermarket.repository;
import com.supermarket.domain.Payment;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {
    Optional<Payment> findByInvoiceId(Long invoiceId);

    @Query("""
        select coalesce(sum(p.amount), 0) from Payment p
        where p.invoice.shift.id = :shiftId
          and p.invoice.status = com.supermarket.domain.Invoice.Status.PAID
          and p.method = :method""")
    BigDecimal sumByShiftIdAndMethod(@Param("shiftId") Long shiftId, @Param("method") Payment.Method method);
}
