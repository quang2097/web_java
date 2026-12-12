package com.supermarket.repository;
import com.supermarket.domain.Account;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, Long> {
    // Entity dùng field public: quan hệ phải nạp sẵn (không qua proxy) thì đọc/ghi field mới đúng.
    @EntityGraph(attributePaths = {"employee", "employee.defaultWarehouse"})
    Optional<Account> findByAccountName(String accountName);

    @EntityGraph(attributePaths = {"employee", "employee.defaultWarehouse"})
    Optional<Account> findWithEmployeeById(Long id);

    @EntityGraph(attributePaths = {"employee", "employee.defaultWarehouse"})
    List<Account> findAllByOrderByIdAsc();

    @EntityGraph(attributePaths = {"employee", "employee.defaultWarehouse"})
    @Query("select a from Account a where lower(a.employee.email) = lower(:email)")
    Optional<Account> findByEmployeeEmail(@Param("email") String email);

    /**
     * Cập nhật hàng loạt nên Hibernate không tăng @Version: đặt PIN không làm hỏng JWT đang dùng.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Account a set a.pinHash = :pinHash where a.id = :id")
    int updatePinHash(@Param("id") Long id, @Param("pinHash") String pinHash);
}
