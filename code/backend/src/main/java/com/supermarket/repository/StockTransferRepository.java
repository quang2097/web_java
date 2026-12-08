package com.supermarket.repository;
import com.supermarket.domain.StockTransfer;
import org.springframework.data.jpa.repository.JpaRepository;
public interface StockTransferRepository extends JpaRepository<StockTransfer, Long> {}
