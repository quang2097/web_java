package com.supermarket.repository;
import com.supermarket.domain.Customer;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerRepository extends JpaRepository<Customer, Long> {
    Optional<Customer> findFirstByPhone(String phone);
    boolean existsByPhone(String phone);

    @Query("""
        select c from Customer c
        where (:q = '' or lower(c.fullName) like lower(concat('%', :q, '%'))
               or (c.phone is not null and c.phone like concat('%', :q, '%')))
        order by c.points desc, c.id desc""")
    List<Customer> search(@Param("q") String q, Pageable page);
}
