package com.supermarket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supermarket.domain.*;
import com.supermarket.repository.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Chặng 2: Đa kho (CENTRAL/RETAIL), điều chuyển kho nguyên tử chống deadlock, phân quyền ADMIN đổi chính sách kho & audit log. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:transfer-policy-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "app.jwt.secret=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE="
})
@AutoConfigureMockMvc
class StockTransferAndPolicyTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountRepository accounts;
    @Autowired EmployeeRepository employees;
    @Autowired AuditLogRepository auditLogs;
    @Autowired PasswordEncoder encoder;

    @BeforeEach void seedAccounts() {
        accounts.deleteAll();
        auditLogs.deleteAll();
        saveAccount("admin", "AdminPass123!", "A001", "Quản trị viên", Role.ADMIN);
        saveAccount("manager", "ManagerPass123!", "M001", "Quản lý kho", Role.MANAGER);
        saveAccount("staff", "StaffPass123!", "S001", "Thu ngân", Role.STAFF);
    }

    private void saveAccount(String username, String password, String code, String name, Role role) {
        var emp = employees.findAll().stream().filter(e -> e.employeeCode.equals(code)).findFirst().orElseGet(() -> {
            var e = new Employee();
            e.employeeCode = code;
            e.fullName = name;
            return employees.save(e);
        });
        var acc = new Account();
        acc.accountName = username;
        acc.passwordHash = encoder.encode(password);
        acc.role = role;
        acc.employee = emp;
        accounts.save(acc);
    }

    private String login(String username, String password) throws Exception {
        var res = mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("accountName", username, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("accessToken").asText();
    }

    @Test void atomicStockTransferUpdatesBothWarehousesRejectsShortageAndEnforcesAdminPolicy() throws Exception {
        String admin = login("admin", "AdminPass123!");
        String manager = login("manager", "ManagerPass123!");
        String staff = login("staff", "StaffPass123!");

        // 1. Tạo Kho Tổng (CENTRAL) và 2 Cửa hàng bán lẻ (RETAIL)
        var centralRes = mvc.perform(post("/api/management/warehouses")
                        .header("Authorization", "Bearer " + manager)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", "KHO-TONG", "name", "Kho Tổng Thủ Đức",
                                "type", "CENTRAL", "idleLockMinutes", 30))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("CENTRAL"))
                .andReturn().getResponse().getContentAsString();
        long centralId = json.readTree(centralRes).get("id").asLong();

        var q1Res = mvc.perform(post("/api/management/warehouses")
                        .header("Authorization", "Bearer " + manager)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "code", "CH-Q1", "name", "Cửa hàng Quận 1",
                                "type", "RETAIL", "idleLockMinutes", 30))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("RETAIL"))
                .andReturn().getResponse().getContentAsString();
        long q1Id = json.readTree(q1Res).get("id").asLong();

        // /api/pos/warehouses chỉ trả các kho RETAIL cho thu ngân mở ca
        var posWhs = json.readTree(mvc.perform(get("/api/pos/warehouses")
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertTrue(posWhs.isArray());
        for (var node : posWhs) {
            assertEquals("RETAIL", node.get("type").asText());
        }

        // 2. Tạo SKU và nhập 50 thùng vào Kho Tổng
        String barcode = "8936017362052";
        mvc.perform(post("/api/management/products")
                        .header("Authorization", "Bearer " + manager)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "Gạo ST25 Ông Cua",
                                "active", true,
                                "skus", List.of(Map.of("code", barcode, "variant", "Túi 5kg", "unit", "túi", "unitPrice", 175000, "vatRate", 8))))))
                .andExpect(status().isNoContent());

        long skuId = json.readTree(mvc.perform(get("/api/pos/skus/by-code/" + barcode)
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vatRate").value(8))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();

        mvc.perform(post("/api/management/imports")
                        .header("Authorization", "Bearer " + manager)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "warehouseId", centralId,
                                "note", "Nhập lô gạo về Kho Tổng",
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 50, "unitCost", 145000))))))
                .andExpect(status().isOk());

        // 3. Chuyển cùng kho bị chặn 400; chuyển vượt tồn kho (60 > 50) bị chặn 409 và không làm lệch tồn
        mvc.perform(post("/api/management/transfers")
                        .header("Authorization", "Bearer " + manager)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fromWarehouseId", centralId, "toWarehouseId", centralId,
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 10))))))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/management/transfers")
                        .header("Authorization", "Bearer " + manager)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fromWarehouseId", centralId, "toWarehouseId", q1Id,
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 60))))))
                .andExpect(status().isConflict());

        // 4. Điều chuyển hợp lệ 18 túi từ KHO-TONG -> CH-Q1
        mvc.perform(post("/api/management/transfers")
                        .header("Authorization", "Bearer " + manager)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "fromWarehouseId", centralId, "toWarehouseId", q1Id,
                                "note", "Tiếp hàng sáng thứ Hai",
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 18))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").isNotEmpty())
                .andExpect(jsonPath("$.fromWarehouseCode").value("KHO-TONG"))
                .andExpect(jsonPath("$.toWarehouseCode").value("CH-Q1"));

        // Tồn theo từng kho: KHO-TONG còn 32, CH-Q1 lên 18, tổng toàn chuỗi vẫn 50
        mvc.perform(get("/api/pos/skus/by-code/" + barcode).param("warehouseId", String.valueOf(centralId))
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stock").value(32));
        mvc.perform(get("/api/pos/skus/by-code/" + barcode).param("warehouseId", String.valueOf(q1Id))
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stock").value(18));
        mvc.perform(get("/api/pos/skus/by-code/" + barcode)
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stock").value(50));

        // 5. Phân quyền cấu hình chính sách kho (/api/admin/warehouses/{id}/policy): MANAGER bị chặn 403, ADMIN đổi được
        mvc.perform(put("/api/admin/warehouses/" + q1Id + "/policy")
                        .header("Authorization", "Bearer " + manager)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("type", "RETAIL", "idleLockMinutes", 60))))
                .andExpect(status().isForbidden());

        mvc.perform(put("/api/admin/warehouses/" + q1Id + "/policy")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("type", "RETAIL", "idleLockMinutes", 15))))
                .andExpect(status().isBadRequest());

        mvc.perform(put("/api/admin/warehouses/" + q1Id + "/policy")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("type", "RETAIL", "idleLockMinutes", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idleLockMinutes").value(0));

        var actions = auditLogs.findAll().stream().map(a -> a.actionType).toList();
        assertTrue(actions.contains("STOCK_TRANSFER"), "Phải ghi audit log STOCK_TRANSFER");
        assertTrue(actions.contains("WAREHOUSE_POLICY_UPDATE"), "Phải ghi audit log WAREHOUSE_POLICY_UPDATE");
    }
}
