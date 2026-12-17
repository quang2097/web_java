package com.supermarket.domain;
import jakarta.persistence.*;

@Entity @Table(name = "employees")
public class Employee {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    @Column(name = "employee_code", nullable = false, unique = true, length = 32) public String employeeCode;
    @Column(name = "full_name", nullable = false, length = 120) public String fullName;
    /** Email nhận mã OTP khôi phục mật khẩu (không bắt buộc). */
    @Column(unique = true, length = 160) public String email;
    /** Kho/cửa hàng trực thuộc, dùng làm lớp 2 khi suy ra kho của hóa đơn. */
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "default_warehouse_id") public Warehouse defaultWarehouse;
}
