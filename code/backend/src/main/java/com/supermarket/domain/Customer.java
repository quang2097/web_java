package com.supermarket.domain;
import jakarta.persistence.*;

@Entity @Table(name = "customers")
public class Customer {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "full_name", nullable = false, length = 120) public String fullName;
    @Column(length = 32, unique = true) public String phone;
    /** Điểm hội viên hiện có. */
    @Column(nullable = false) public int points;
    @Version public long version;
}
