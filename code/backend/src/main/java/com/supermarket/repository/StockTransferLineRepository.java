package com.supermarket.repository;
import com.supermarket.domain.StockTransferLine;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockTransferLineRepository extends JpaRepository<StockTransferLine, Long> {
    @EntityGraph(attributePaths = {"sku", "sku.product"})
    List<StockTransferLine> findByTransferIdOrderByIdAsc(Long transferId);
}
