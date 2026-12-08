package com.supermarket.repository;

import com.supermarket.domain.ImportLine;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ImportLineRepository extends JpaRepository<ImportLine, Long> {
    @EntityGraph(attributePaths = {"sku", "sku.product"})
    List<ImportLine> findByReceiptIdOrderByIdAsc(Long receiptId);

    @Query("select l from ImportLine l where l.sku.id = :skuId order by l.receipt.createdAt desc, l.id desc")
    List<ImportLine> findLatestBySkuId(@Param("skuId") Long skuId, Pageable page);
}
