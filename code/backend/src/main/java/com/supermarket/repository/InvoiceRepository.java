package com.supermarket.repository;
import com.supermarket.domain.Invoice;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {
    @EntityGraph(attributePaths = {"employee", "customer", "warehouse", "shift"})
    Optional<Invoice> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"employee", "customer", "warehouse", "shift"})
    @Query("select i from Invoice i where i.status = com.supermarket.domain.Invoice.Status.PAID and i.paidAt >= :from and i.paidAt < :to")
    List<Invoice> findPaidBetween(@Param("from") Instant from, @Param("to") Instant to);

    @EntityGraph(attributePaths = {"employee", "customer", "warehouse", "shift"})
    @Query("select i from Invoice i order by i.createdAt desc")
    List<Invoice> findRecent(Pageable page);

    @EntityGraph(attributePaths = {"employee", "customer", "warehouse", "shift"})
    @Query("""
        select i from Invoice i
        where i.status = com.supermarket.domain.Invoice.Status.DRAFT
          and (i.warehouse.id = :warehouseId or i.warehouse is null)
        order by i.createdAt desc""")
    List<Invoice> findDraftsForWarehouse(@Param("warehouseId") Long warehouseId);
}
