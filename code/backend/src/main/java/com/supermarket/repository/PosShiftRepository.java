package com.supermarket.repository;
import com.supermarket.domain.PosShift;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PosShiftRepository extends JpaRepository<PosShift, Long> {
    @EntityGraph(attributePaths = {"employee", "warehouse"})
    Optional<PosShift> findFirstByEmployeeIdAndStatusOrderByOpenedAtDesc(Long employeeId, PosShift.Status status);

    @EntityGraph(attributePaths = {"employee", "warehouse"})
    Optional<PosShift> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"employee", "warehouse"})
    @Query("select s from PosShift s order by s.openedAt desc")
    List<PosShift> findRecent(Pageable page);
}
