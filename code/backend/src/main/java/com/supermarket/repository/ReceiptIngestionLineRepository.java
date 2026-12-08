package com.supermarket.repository;

import com.supermarket.domain.ReceiptIngestionLine;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReceiptIngestionLineRepository extends JpaRepository<ReceiptIngestionLine, Long> {
    @EntityGraph(attributePaths = {"matchedSku", "matchedSku.product"})
    List<ReceiptIngestionLine> findByIngestionIdOrderByIdAsc(Long ingestionId);
}
