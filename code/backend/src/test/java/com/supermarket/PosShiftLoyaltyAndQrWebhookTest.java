package com.supermarket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supermarket.domain.*;
import com.supermarket.modules.pos.QrPaymentService;
import com.supermarket.repository.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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

/**
 * Chặng 2: Mở/Kết ca POS, đơn nháp (Hold Bill), tích/tiêu điểm hội viên, chiết khấu %, VAT 8%/10%
 * và đối soát QR động qua Webhook HMAC-SHA256 Idempotent + Sandbox Simulator.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:pos-shift-qr-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "app.jwt.secret=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
    "app.payment.webhook-secret=test-hmac-secret-key-2026",
    "app.payment.sandbox-enabled=true"
})
@AutoConfigureMockMvc
class PosShiftLoyaltyAndQrWebhookTest {
    private static final String WEBHOOK_SECRET = "test-hmac-secret-key-2026";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountRepository accounts;
    @Autowired EmployeeRepository employees;
    @Autowired CustomerRepository customers;
    @Autowired AuditLogRepository auditLogs;
    @Autowired PasswordEncoder encoder;

    @BeforeEach void seed() {
        accounts.deleteAll();
        auditLogs.deleteAll();
        saveAccount("manager", "ManagerPass123!", "M001", "Quản lý cửa hàng", Role.MANAGER);
        saveAccount("staff", "StaffPass123!", "S001", "Thu ngân ca sáng", Role.STAFF);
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

    @Test void fullPosShiftDraftEditLoyaltyVatHmacWebhookIdempotencyAndCashCloseFlow() throws Exception {
        String manager = login("manager", "ManagerPass123!");
        String staff = login("staff", "StaffPass123!");

        // 1. Tạo Kho Tổng (CENTRAL) và Cửa hàng Quận 1 (RETAIL, khóa màn hình 60 phút)
        long centralId = json.readTree(mvc.perform(post("/api/management/warehouses")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "KHO-TONG", "name", "Kho Tổng", "type", "CENTRAL"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        long storeQ1Id = json.readTree(mvc.perform(post("/api/management/warehouses")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "CH-Q1", "name", "Market Chain Q1", "type", "RETAIL", "idleLockMinutes", 60))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        // Tạo 2 mặt hàng (VAT 8% và VAT 10%) và nhập 20 đơn vị mỗi loại vào CH-Q1
        mvc.perform(post("/api/management/products").header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Sữa tươi Vinamilk", "active", true,
                                "skus", List.of(Map.of("code", "8930001", "variant", "Thùng 48 hộp", "unit", "thùng", "unitPrice", 200000, "vatRate", 8))))))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/management/products").header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Cà phê Trung Nguyên", "active", true,
                                "skus", List.of(Map.of("code", "8930002", "variant", "Gói 500g", "unit", "gói", "unitPrice", 100000, "vatRate", 10))))))
                .andExpect(status().isNoContent());

        long milkSkuId = json.readTree(mvc.perform(get("/api/pos/skus/by-code/8930001").header("Authorization", "Bearer " + staff))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
        long coffeeSkuId = json.readTree(mvc.perform(get("/api/pos/skus/by-code/8930002").header("Authorization", "Bearer " + staff))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();

        mvc.perform(post("/api/management/imports").header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("warehouseId", storeQ1Id,
                                "lines", List.of(
                                        Map.of("skuId", milkSkuId, "quantity", 20, "unitCost", 160000),
                                        Map.of("skuId", coffeeSkuId, "quantity", 20, "unitCost", 75000))))))
                .andExpect(status().isOk());

        // 2. Mở ca POS: chưa mở ca trả 204; mở tại KHO-TONG bị chặn 400; mở tại CH-Q1 với quỹ đầu ca 2.000.000đ
        mvc.perform(get("/api/pos/shifts/current").header("Authorization", "Bearer " + staff))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/pos/shifts/open").header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("warehouseId", centralId, "openingCash", 2000000))))
                .andExpect(status().isBadRequest());

        var shiftRes = json.readTree(mvc.perform(post("/api/pos/shifts/open")
                        .header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("warehouseId", storeQ1Id, "openingCash", 2000000))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouseCode").value("CH-Q1"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andReturn().getResponse().getContentAsString());
        long shiftId = shiftRes.get("id").asLong();

        // Không được mở chồng ca thứ 2 khi chưa kết ca; /api/auth/me phản ánh kho CH-Q1 và idleLockMinutes = 60
        mvc.perform(post("/api/pos/shifts/open").header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("warehouseId", storeQ1Id, "openingCash", 1000000))))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouseId").value(storeQ1Id))
                .andExpect(jsonPath("$.idleLockMinutes").value(60));

        // 3. Tạo nhanh hội viên tại quầy và cấp sẵn 30 điểm để kiểm chứng tiêu điểm + tích điểm
        var memberJson = json.readTree(mvc.perform(post("/api/pos/customers")
                        .header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("fullName", "Phạm Thị Mai", "phone", "0903128456"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long memberId = memberJson.get("id").asLong();
        var memberEntity = customers.findById(memberId).orElseThrow();
        memberEntity.points = 30;
        customers.saveAndFlush(memberEntity);

        mvc.perform(get("/api/pos/customers").param("q", "0903").header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].points").value(30));

        // 4. Tạo đơn DRAFT (Hold Bill), tạo QR attempt cũ, sau đó gọi lại đơn nháp để sửa giỏ + áp chiết khấu 10% + tiêu 20 điểm
        var draftJson = json.readTree(mvc.perform(post("/api/pos/invoices")
                        .header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "lines", List.of(Map.of("skuId", milkSkuId, "quantity", 1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouseCode").value("CH-Q1"))
                .andExpect(jsonPath("$.shiftId").value(shiftId))
                .andReturn().getResponse().getContentAsString());
        long invoiceId = draftJson.get("id").asLong();

        mvc.perform(get("/api/pos/invoices/drafts").header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(invoiceId));

        String oldOrderRef = json.readTree(mvc.perform(post("/api/pos/invoices/" + invoiceId + "/qr-attempt")
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("merchantOrderRef").asText();

        // Sửa đơn nháp: 2 thùng sữa (400.000đ, VAT 8%) + 1 gói cà phê (100.000đ, VAT 10%) -> subtotal = 500.000đ
        // Chiết khấu 10% = 50.000đ + tiêu 20 điểm = 20.000đ -> discountAmount = 70.000đ -> netSubtotal = 430.000đ (tỷ lệ 0.86)
        // VAT sữa = round(344.000 * 8%) = 27.520đ; VAT cà phê = round(86.000 * 10%) = 8.600đ -> vatAmount = 36.120đ
        // total = 430.000 + 36.120 = 466.120đ -> pointsEarned = floor(466.120 / 100.000) = 4 điểm
        mvc.perform(put("/api/pos/invoices/" + invoiceId)
                        .header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "lines", List.of(
                                        Map.of("skuId", milkSkuId, "quantity", 2),
                                        Map.of("skuId", coffeeSkuId, "quantity", 1)),
                                "customerPhone", "0903128456",
                                "discountPercent", 10,
                                "redeemPoints", 20))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subtotal").value(500000))
                .andExpect(jsonPath("$.discountAmount").value(70000))
                .andExpect(jsonPath("$.pointsRedeemed").value(20))
                .andExpect(jsonPath("$.vatAmount").value(36120))
                .andExpect(jsonPath("$.total").value(466120))
                .andExpect(jsonPath("$.pointsEarned").value(4));

        // Khi đơn còn ở trạng thái DRAFT, tồn kho CH-Q1 vẫn nguyên 20
        mvc.perform(get("/api/pos/skus/by-code/8930001").param("warehouseId", String.valueOf(storeQ1Id))
                        .header("Authorization", "Bearer " + staff))
                .andExpect(jsonPath("$.stock").value(20));

        // Attempt QR cũ đã bị hủy khi sửa giỏ hàng
        byte[] oldWebhookBody = json.writeValueAsBytes(Map.of("merchantOrderRef", oldOrderRef, "amount", 216000, "transactionId", "TX-OLD"));
        mvc.perform(post("/api/payments/webhook").contentType(APPLICATION_JSON)
                        .header("X-Payment-Signature", QrPaymentService.hmacSha256Hex(oldWebhookBody, WEBHOOK_SECRET))
                        .content(oldWebhookBody))
                .andExpect(status().isConflict());

        // 5. Tạo QR attempt mới cho tổng tiền 466.120đ và kiểm chứng chữ ký HMAC + Idempotency
        var qrAttempt = json.readTree(mvc.perform(post("/api/pos/invoices/" + invoiceId + "/qr-attempt")
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(466120))
                .andReturn().getResponse().getContentAsString());
        String orderRef = qrAttempt.get("merchantOrderRef").asText();

        byte[] validBody = json.writeValueAsBytes(Map.of(
                "merchantOrderRef", orderRef,
                "amount", new BigDecimal("466120"),
                "transactionId", "NAPAS-998877"));

        // Chữ ký HMAC giả mạo -> 401 Unauthorized
        mvc.perform(post("/api/payments/webhook").contentType(APPLICATION_JSON)
                        .header("X-Payment-Signature", "0".repeat(64))
                        .content(validBody))
                .andExpect(status().isUnauthorized());

        // Chữ ký đúng nhưng sai số tiền -> 400 Bad Request
        byte[] wrongAmountBody = json.writeValueAsBytes(Map.of(
                "merchantOrderRef", orderRef,
                "amount", new BigDecimal("100000"),
                "transactionId", "NAPAS-WRONG"));
        mvc.perform(post("/api/payments/webhook").contentType(APPLICATION_JSON)
                        .header("X-Payment-Signature", QrPaymentService.hmacSha256Hex(wrongAmountBody, WEBHOOK_SECRET))
                        .content(wrongAmountBody))
                .andExpect(status().isBadRequest());

        // Chữ ký HMAC hợp lệ -> 200 OK {"status": "PAID"}
        String validSig = QrPaymentService.hmacSha256Hex(validBody, WEBHOOK_SECRET);
        mvc.perform(post("/api/payments/webhook").contentType(APPLICATION_JSON)
                        .header("X-Payment-Signature", "sha256=" + validSig)
                        .content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));

        // Gọi lặp Webhook lần 2 (Idempotent) -> 200 OK {"status": "ALREADY_PROCESSED"}, KHÔNG trừ kho hay cộng điểm lần 2!
        mvc.perform(post("/api/payments/webhook").contentType(APPLICATION_JSON)
                        .header("X-Payment-Signature", validSig)
                        .content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ALREADY_PROCESSED"));

        // Kiểm chứng tồn kho CH-Q1: sữa 20 -> 18, cà phê 20 -> 19; điểm hội viên: 30 - 20 + 4 = 14 điểm
        mvc.perform(get("/api/pos/skus/by-code/8930001").param("warehouseId", String.valueOf(storeQ1Id))
                        .header("Authorization", "Bearer " + staff))
                .andExpect(jsonPath("$.stock").value(18));
        mvc.perform(get("/api/pos/skus/by-code/8930002").param("warehouseId", String.valueOf(storeQ1Id))
                        .header("Authorization", "Bearer " + staff))
                .andExpect(jsonPath("$.stock").value(19));
        assertEquals(14, customers.findById(memberId).orElseThrow().points);

        // 6. Thêm 1 đơn tiền mặt (1 gói cà phê = 100.000 + 10% VAT = 110.000đ) và 1 đơn QR qua Sandbox Simulator (110.000đ)
        long cashInvId = json.readTree(mvc.perform(post("/api/pos/invoices")
                        .header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("lines", List.of(Map.of("skuId", coffeeSkuId, "quantity", 1))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(110000))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();

        mvc.perform(post("/api/pos/invoices/" + cashInvId + "/pay")
                        .header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("method", "CASH", "received", 150000))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.changeAmount").value(40000));

        long simInvId = json.readTree(mvc.perform(post("/api/pos/invoices")
                        .header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("lines", List.of(Map.of("skuId", coffeeSkuId, "quantity", 1))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        String simRef = json.readTree(mvc.perform(post("/api/pos/invoices/" + simInvId + "/qr-attempt")
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("merchantOrderRef").asText();
        mvc.perform(post("/api/pos/payment-attempts/" + simRef + "/simulate-webhook")
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));

        // 7. Kết ca & kiểm quỹ: đầu ca 2.000.000 + tiền mặt 110.000 = expectedCash 2.110.000; chuyển khoản = 466.120 + 110.000 = 576.120
        // Thực đếm 2.105.000 -> chênh lệch -5.000đ
        mvc.perform(post("/api/pos/shifts/" + shiftId + "/close")
                        .header("Authorization", "Bearer " + staff).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("closingCashActual", 2105000, "note", "Thiếu 5k tiền lẻ"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.cashSales").value(110000))
                .andExpect(jsonPath("$.transferSales").value(576120))
                .andExpect(jsonPath("$.expectedCash").value(2110000))
                .andExpect(jsonPath("$.cashDifference").value(-5000));

        assertTrue(auditLogs.findAll().stream().anyMatch(a -> a.actionType.equals("SHIFT_CLOSE")));
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> a.actionType.equals("QR_WEBHOOK_PAID")));
    }
}
