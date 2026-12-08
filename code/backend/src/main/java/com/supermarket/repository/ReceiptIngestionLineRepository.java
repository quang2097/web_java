package com.supermarket.repository;
import com.supermarket.domain.ReceiptIngestionLine;
import org.springframework.data.jpa.repository.JpaRepository;
public interface ReceiptIngestionLineRepository extends JpaRepository<ReceiptIngestionLine, Long> {}
