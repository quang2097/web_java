package com.supermarket.repository;
import com.supermarket.domain.StockTransfer;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StockTransferRepository extends JpaRepository<StockTransfer, Long> {
    @EntityGraph(attributePaths = {"fromWarehouse", "toWarehouse", "employee"})
    @Query("select t from StockTransfer t order by t.createdAt desc, t.id desc")
    List<StockTransfer> findRecent(Pageable page);
}
