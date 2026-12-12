package com.supermarket.repository;
import com.supermarket.domain.Warehouse;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WarehouseRepository extends JpaRepository<Warehouse, Long> {
    Optional<Warehouse> findFirstByOrderByIdAsc();
    Optional<Warehouse> findFirstByTypeOrderByIdAsc(Warehouse.Type type);
    List<Warehouse> findAllByOrderByIdAsc();
    List<Warehouse> findByTypeOrderByIdAsc(Warehouse.Type type);
    boolean existsByCode(String code);
}
