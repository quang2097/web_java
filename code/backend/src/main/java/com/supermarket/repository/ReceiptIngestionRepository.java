package com.supermarket.repository;

import com.supermarket.domain.ReceiptIngestion;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReceiptIngestionRepository extends JpaRepository<ReceiptIngestion, Long> {
    @EntityGraph(attributePaths = {"matchedSupplier", "targetWarehouse", "approvedReceipt", "handledBy"})
    Optional<ReceiptIngestion> findByFileSha256(String fileSha256);

    boolean existsByFileSha256(String fileSha256);

    @EntityGraph(attributePaths = {"matchedSupplier", "targetWarehouse", "approvedReceipt", "handledBy"})
    Optional<ReceiptIngestion> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"matchedSupplier", "targetWarehouse", "approvedReceipt", "handledBy"})
    List<ReceiptIngestion> findAllByOrderByCreatedAtDescIdDesc();

    @EntityGraph(attributePaths = {"matchedSupplier", "targetWarehouse", "approvedReceipt", "handledBy"})
    List<ReceiptIngestion> findByStatusOrderByCreatedAtDescIdDesc(ReceiptIngestion.Status status);
}
