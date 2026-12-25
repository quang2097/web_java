package com.supermarket;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Các lỗi phát hiện khi kiểm thử 20/12/2026: thu ngân thao tác hóa đơn/ca của cửa hàng khác,
 * chiết khấu không giới hạn, tiền khách đưa vô lý, dò mật khẩu, nhập kho thiếu mặt hàng, SĐT không hợp lệ.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:pos-access-limits-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "app.jwt.secret=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
    "app.pos.staff-max-discount-percent=20",
    "app.pos.max-cash-change-vnd=5000000",
    "app.auth.max-login-failures=5"
})
@AutoConfigureMockMvc
class PosAccessControlAndLimitsTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountRepository accounts;
    @Autowired EmployeeRepository employees;
    @Autowired WarehouseRepository warehouses;
    @Autowired PasswordEncoder encoder;

    long storeA, storeB, skuId;
    String manager, staffA, staffB;

    @BeforeEach void seed() throws Exception {
        accounts.deleteAll();
        saveAccount("mgr", "ManagerPass123!", "AC-M1", Role.MANAGER, null);
        manager = login("mgr", "ManagerPass123!");
        storeA = createStore("AC-A");
        storeB = createStore("AC-B");
        saveAccount("staffa", "StaffAPass123!", "AC-S1", Role.STAFF, storeA);
        saveAccount("staffb", "StaffBPass123!", "AC-S2", Role.STAFF, storeB);
        staffA = login("staffa", "StaffAPass123!");
        staffB = login("staffb", "StaffBPass123!");

        String code = "AC" + System.nanoTime();
        mvc.perform(auth(post("/api/management/products"), manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Nước suối", "active", true,
                                "skus", List.of(Map.of("code", code, "variant", "Chai", "unit", "chai", "unitPrice", 10000, "vatRate", 0))))))
                .andExpect(status().isNoContent());
        skuId = read(mvc.perform(auth(get("/api/pos/skus/by-code/" + code), staffA))).get("id").asLong();
        mvc.perform(auth(post("/api/management/imports"), manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("warehouseId", storeA,
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 50, "unitCost", 5000))))))
                .andExpect(status().isOk());
    }

    @Test void staffCannotTouchInvoicesOrOpenShiftsOfAnotherStore() throws Exception {
        mvc.perform(auth(post("/api/pos/shifts/open"), staffA).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("warehouseId", storeB, "openingCash", 0))))
                .andExpect(status().isForbidden());

        long invoiceId = createInvoice(staffA, Map.of("lines", List.of(Map.of("skuId", skuId, "quantity", 2)))).get("id").asLong();

        mvc.perform(auth(get("/api/pos/invoices/" + invoiceId), staffB)).andExpect(status().isForbidden());
        mvc.perform(auth(put("/api/pos/invoices/" + invoiceId), staffB).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("lines", List.of(Map.of("skuId", skuId, "quantity", 1))))))
                .andExpect(status().isForbidden());
        mvc.perform(auth(post("/api/pos/invoices/" + invoiceId + "/pay"), staffB).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("method", "CASH", "received", 20000))))
                .andExpect(status().isForbidden());
        mvc.perform(auth(post("/api/pos/invoices/" + invoiceId + "/qr-attempt"), staffB)).andExpect(status().isForbidden());
        mvc.perform(auth(post("/api/pos/invoices/" + invoiceId + "/cancel"), staffB)).andExpect(status().isForbidden());

        // Chủ hóa đơn và quản lý vẫn thao tác bình thường.
        mvc.perform(auth(get("/api/pos/invoices/" + invoiceId), staffA)).andExpect(status().isOk());
        mvc.perform(auth(get("/api/pos/invoices/" + invoiceId), manager)).andExpect(status().isOk());
        mvc.perform(auth(post("/api/pos/invoices/" + invoiceId + "/pay"), staffA).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("method", "CASH", "received", 20000))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
    }

    @Test void staffDiscountAndCashChangeAreCapped() throws Exception {
        mvc.perform(auth(post("/api/pos/invoices"), staffA).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("lines", List.of(Map.of("skuId", skuId, "quantity", 1)), "discountPercent", 21))))
                .andExpect(status().isForbidden());
        createInvoice(staffA, Map.of("lines", List.of(Map.of("skuId", skuId, "quantity", 1)), "discountPercent", 20));
        createInvoice(manager, Map.of("lines", List.of(Map.of("skuId", skuId, "quantity", 1)), "discountPercent", 100));
        mvc.perform(auth(get("/api/pos/payment-config"), staffA)).andExpect(jsonPath("$.maxDiscountPercent").value(20));
        mvc.perform(auth(get("/api/pos/payment-config"), manager)).andExpect(jsonPath("$.maxDiscountPercent").value(100));

        long invoiceId = createInvoice(staffA, Map.of("lines", List.of(Map.of("skuId", skuId, "quantity", 1)))).get("id").asLong();
        mvc.perform(auth(post("/api/pos/invoices/" + invoiceId + "/pay"), staffA).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("method", "CASH", "received", 972020000))))
                .andExpect(status().isBadRequest());
        mvc.perform(auth(post("/api/pos/invoices/" + invoiceId + "/pay"), staffA).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("method", "CASH", "received", 500000))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.payment.changeAmount").value(490000));
    }

    @Test void invalidPhoneAndImportWithoutSkuAreRejectedWith400() throws Exception {
        for (String phone : List.of("++++++++", "+0+1+2+3+4+5+6+7", "1234567")) {
            mvc.perform(auth(post("/api/pos/customers"), staffA).contentType(APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("fullName", "Khách", "phone", phone))))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(auth(post("/api/pos/customers"), staffA).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("fullName", "Khách", "phone", "+84 912 345 678"))))
                .andExpect(status().isOk());

        var line = new java.util.HashMap<String, Object>();
        line.put("skuId", null); line.put("quantity", 1); line.put("unitCost", 1000);
        mvc.perform(auth(post("/api/management/imports"), manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("warehouseId", storeA, "lines", List.of(line)))))
                .andExpect(status().isBadRequest());
    }

    @Test void repeatedWrongPasswordsTemporarilyLockLogin() throws Exception {
        saveAccount("victim", "VictimPass123!", "AC-V1", Role.STAFF, storeA);
        for (int i = 0; i < 4; i++) loginStatus("victim", "WrongPassword1!", 401);
        loginStatus("victim", "WrongPassword1!", 401);   // lần sai thứ 5 kích hoạt khóa
        loginStatus("victim", "VictimPass123!", 429);   // mật khẩu đúng cũng bị chặn trong thời gian khóa
        loginStatus("staffa", "StaffAPass123!", 200);   // tài khoản khác không bị ảnh hưởng
    }

    // ---- helpers ----

    private void saveAccount(String username, String password, String code, Role role, Long warehouseId) {
        var emp = employees.findAll().stream().filter(e -> e.employeeCode.equals(code)).findFirst().orElseGet(() -> {
            var e = new Employee();
            e.employeeCode = code;
            e.fullName = username;
            return e;
        });
        emp.defaultWarehouse = warehouseId == null ? null : warehouses.findById(warehouseId).orElseThrow();
        emp = employees.save(emp);
        var acc = new Account();
        acc.accountName = username;
        acc.passwordHash = encoder.encode(password);
        acc.role = role;
        acc.employee = emp;
        accounts.save(acc);
    }

    private long createStore(String code) throws Exception {
        var existing = warehouses.findAll().stream().filter(w -> w.code.equals(code)).findFirst();
        if (existing.isPresent()) return existing.get().id;
        return read(mvc.perform(auth(post("/api/management/warehouses"), manager).contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("code", code, "name", "Cửa hàng " + code, "type", "RETAIL"))))
                .andExpect(status().isOk())).get("id").asLong();
    }

    private JsonNode createInvoice(String token, Map<String, Object> body) throws Exception {
        return read(mvc.perform(auth(post("/api/pos/invoices"), token).contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(body))).andExpect(status().isOk()));
    }

    private String login(String username, String password) throws Exception {
        return read(mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("accountName", username, "password", password))))
                .andExpect(status().isOk())).get("accessToken").asText();
    }

    private void loginStatus(String username, String password, int expected) throws Exception {
        mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("accountName", username, "password", password))))
                .andExpect(status().is(expected));
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder req, String token) {
        return req.header("Authorization", "Bearer " + token);
    }

    private JsonNode read(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
