package com.supermarket.domain;
import jakarta.persistence.*;

@Entity @Table(name = "warehouses")
public class Warehouse {
    public enum Type { CENTRAL, RETAIL }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(nullable = false, unique = true, length = 32) public String code;
    @Column(nullable = false, length = 120) public String name;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) public Type type = Type.RETAIL;
    /** Số phút không thao tác trước khi quầy tự khóa PIN: 0 (tắt), 30 hoặc 60. */
    @Column(name = "idle_lock_minutes", nullable = false) public int idleLockMinutes = 30;
}
