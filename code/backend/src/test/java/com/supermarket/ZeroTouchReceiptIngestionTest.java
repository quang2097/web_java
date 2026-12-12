package com.supermarket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supermarket.domain.*;
import com.supermarket.modules.ai.SseHub;
import com.supermarket.repository.*;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Chặng 3: Vé SSE dùng 1 lần (30s), WatchService tự đọc ảnh phiếu giao hàng mới trong incoming-receipts/,
 * khử trùng bằng SHA-256, cảnh báo tăng giá nhập, duyệt cộng tồn kho, gợi ý điều chuyển kho và xuất CSV UTF-8 BOM.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:zero-touch-ai-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "app.jwt.secret=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
    "app.ai.ollama-enabled=false",
    "app.ai.watcher-stabilize-ms=60"
})
@AutoConfigureMockMvc
class ZeroTouchReceiptIngestionTest {
    // Ảnh PNG 1x1 hợp lệ chuẩn để kiểm thử luồng thả tệp ảnh
    private static final byte[] TINY_PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");

    private static Path tempRoot;
    private static Path incomingDir;
    private static Path processedDir;
    private static Path failedDir;

    @DynamicPropertySource
    static void registerTempDirs(DynamicPropertyRegistry registry) throws Exception {
        tempRoot = Files.createTempDirectory("marketchain-watch-test-");
        incomingDir = Files.createDirectories(tempRoot.resolve("incoming"));
        processedDir = Files.createDirectories(tempRoot.resolve("processed"));
        failedDir = Files.createDirectories(tempRoot.resolve("failed"));
        registry.add("app.ai.receipts-incoming-dir", () -> incomingDir.toString());
        registry.add("app.ai.receipts-processed-dir", () -> processedDir.toString());
        registry.add("app.ai.receipts-failed-dir", () -> failedDir.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountRepository accounts;
    @Autowired EmployeeRepository employees;
    @Autowired ReceiptIngestionRepository ingestions;
    @Autowired ReceiptIngestionLineRepository ingestionLines;
    @Autowired SseHub sseHub;
    @Autowired PasswordEncoder encoder;

    @BeforeEach void seedAccounts() {
        ingestionLines.deleteAll();
        ingestions.deleteAll();
        accounts.deleteAll();
        sseHub.clearRecentEvents();
        saveAccount("manager", "ManagerPass123!", "M001", "Quản lý chuỗi", Role.MANAGER);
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

    @Test void singleUseSseTicketWatchServiceSha256DedupeApproveTransferSuggestionAndCsvExport() throws Exception {
        String manager = login("manager", "ManagerPass123!");
        String staff = login("staff", "StaffPass123!");

        // 1. Kiểm chứng vé SSE dùng 1 lần: STAFF bị chặn 403, vé giả 401, vé thật mở được đúng 1 lần rồi hủy ngay
        mvc.perform(post("/api/management/events/ticket").header("Authorization", "Bearer " + staff))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/management/events").param("ticket", "fake-ticket"))
                .andExpect(status().isUnauthorized());

        String ticket = json.readTree(mvc.perform(post("/api/management/events/ticket")
                        .header("Authorization", "Bearer " + manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresIn").value(30))
                .andReturn().getResponse().getContentAsString()).get("ticket").asText();

        mvc.perform(get("/api/management/events").param("ticket", ticket))
                .andExpect(status().isOk());
        mvc.perform(get("/api/management/events").param("ticket", ticket))
                .andExpect(status().isUnauthorized());

        // 2. Tạo Kho Tổng (CENTRAL), Cửa hàng Q1 (RETAIL), Nhà cung cấp Vinamilk và SKU sữa tươi
        long centralId = json.readTree(mvc.perform(post("/api/management/warehouses")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "KHO-TONG", "name", "Kho Tổng Thủ Đức", "type", "CENTRAL"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        long storeQ1Id = json.readTree(mvc.perform(post("/api/management/warehouses")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "CH-Q1", "name", "Cửa hàng Quận 1", "type", "RETAIL"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        long supplierId = json.readTree(mvc.perform(post("/api/management/suppliers")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Công ty CP Sữa Việt Nam Vinamilk", "phone", "02854155555"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        String barcode = "8934673100113";
        mvc.perform(post("/api/management/products")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "Sữa tươi tiệt trùng Vinamilk",
                                "active", true,
                                "skus", List.of(Map.of("code", barcode, "variant", "Lốc 4 hộp", "unit", "lốc", "unitPrice", 35000, "vatRate", 8))))))
                .andExpect(status().isNoContent());

        long skuId = json.readTree(mvc.perform(get("/api/pos/skus/by-code/" + barcode)
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        // Nhập lô đầu tiên giá 26.000đ vào Kho Tổng (25 lốc) và CH-Q1 (2 lốc, đặt ngưỡng min = 10 để kích hoạt gợi ý điều chuyển)
        mvc.perform(post("/api/management/imports")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "warehouseId", centralId, "supplierId", supplierId,
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 25, "unitCost", 26000))))))
                .andExpect(status().isOk());

        mvc.perform(post("/api/management/imports")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "warehouseId", storeQ1Id, "supplierId", supplierId,
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 2, "unitCost", 26000))))))
                .andExpect(status().isOk());

        var q1InvList = json.readTree(mvc.perform(get("/api/management/inventory")
                        .param("warehouseId", String.valueOf(storeQ1Id))
                        .header("Authorization", "Bearer " + manager))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long q1InvId = q1InvList.get(0).get("id").asLong();
        mvc.perform(put("/api/management/inventory/" + q1InvId + "/min-quantity")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("minQuantity", 10))))
                .andExpect(status().isNoContent());

        // 3. Thả tệp ảnh phiếu giao hàng mới (giá nhập mới 29.000đ > 26.000đ) vào thư mục incoming-receipts/
        byte[] receiptBytes = buildReceiptImageBytes(
                "SUPPLIER: Vinamilk\n" + barcode + " | Sua tuoi tiet trung Vinamilk | 15 | 29000\n");
        Path droppedFile = incomingDir.resolve("scan_phieu_vinamilk_01.png");
        Files.write(droppedFile, receiptBytes);

        // Chờ WatchService tự động bắt tệp, tạo phiếu DRAFT và phát sự kiện RECEIPT_PARSED qua SseHub
        waitUntil(() -> ingestions.count() == 1 && !Files.exists(droppedFile), 5000);
        assertTrue(sseHub.recentEvents().stream().anyMatch(e -> e.event().equals("RECEIPT_PARSED")),
                "SseHub phải phát sự kiện RECEIPT_PARSED");

        var draftList = json.readTree(mvc.perform(get("/api/management/receipt-ingestions")
                        .param("status", "DRAFT")
                        .header("Authorization", "Bearer " + manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("DRAFT"))
                .andExpect(jsonPath("$[0].matchedSupplierId").value(supplierId))
                .andExpect(jsonPath("$[0].lines[0].matchedSkuId").value(skuId))
                .andExpect(jsonPath("$[0].lines[0].confidence").value("HIGH"))
                .andExpect(jsonPath("$[0].lines[0].quantity").value(15))
                .andExpect(jsonPath("$[0].lines[0].unitCost").value(29000))
                .andExpect(jsonPath("$[0].lines[0].prevUnitCost").value(26000))
                .andExpect(jsonPath("$[0].lines[0].lineWarning").value(org.hamcrest.Matchers.containsString("29000")))
                .andReturn().getResponse().getContentAsString());
        long ingestionId = draftList.get(0).get("id").asLong();

        // Khi chưa bấm Duyệt, tồn kho tại Kho Tổng vẫn giữ nguyên là 25
        mvc.perform(get("/api/pos/skus/by-code/" + barcode).param("warehouseId", String.valueOf(centralId))
                        .header("Authorization", "Bearer " + staff))
                .andExpect(jsonPath("$.stock").value(25));

        // 4. Thả lại cùng nội dung tệp ảnh (trùng SHA-256) dưới tên khác -> KHÔNG tạo phiếu nháp đúp, phát RECEIPT_DUPLICATE
        Path duplicateDrop = incomingDir.resolve("scan_phieu_copy_lan_2.png");
        Files.write(duplicateDrop, receiptBytes);
        waitUntil(() -> !Files.exists(duplicateDrop)
                && sseHub.recentEvents().stream().anyMatch(e -> e.event().equals("RECEIPT_DUPLICATE")), 5000);
        assertEquals(1, ingestions.count(), "Trùng SHA-256 không được sinh bản ghi thứ 2");

        // 5. Quản lý bấm Duyệt phiếu nháp -> tạo phiếu nhập thật và cộng tồn Kho Tổng từ 25 lên 40
        mvc.perform(post("/api/management/receipt-ingestions/" + ingestionId + "/approve")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "warehouseId", centralId,
                                "supplierId", supplierId,
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 15, "unitCost", 29000))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.approvedReceiptId").isNumber());

        // Duyệt lặp lần 2 bị chặn 409
        mvc.perform(post("/api/management/receipt-ingestions/" + ingestionId + "/approve")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict());

        mvc.perform(get("/api/pos/skus/by-code/" + barcode).param("warehouseId", String.valueOf(centralId))
                        .header("Authorization", "Bearer " + staff))
                .andExpect(jsonPath("$.stock").value(40));

        // 6. Gợi ý điều chuyển kho từ KHO-TONG (40 lốc) sang CH-Q1 (2 lốc < ngưỡng 10) & Hỏi trợ lý AI
        mvc.perform(get("/api/management/reports/transfer-suggestions")
                        .header("Authorization", "Bearer " + manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fromWarehouseCode").value("KHO-TONG"))
                .andExpect(jsonPath("$[0].toWarehouseCode").value("CH-Q1"))
                .andExpect(jsonPath("$[0].skuId").value(skuId));

        mvc.perform(post("/api/management/ai/chat")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("question", "Có gợi ý điều chuyển chi nhánh nào hôm nay không?"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("KHO-TONG")))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("CH-Q1")));

        // 7. Xuất báo cáo CSV có UTF-8 BOM (\uFEFF -> 0xEF, 0xBB, 0xBF) để mở thẳng bằng Excel tiếng Việt
        byte[] csvBytes = mvc.perform(get("/api/management/reports/export.csv")
                        .param("days", "14")
                        .header("Authorization", "Bearer " + manager))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString(".csv")))
                .andReturn().getResponse().getContentAsByteArray();

        assertTrue(csvBytes.length > 3);
        assertEquals((byte) 0xEF, csvBytes[0]);
        assertEquals((byte) 0xBB, csvBytes[1]);
        assertEquals((byte) 0xBF, csvBytes[2]);
        String csvText = new String(csvBytes, StandardCharsets.UTF_8);
        assertTrue(csvText.contains("BÁO CÁO KINH DOANH MARKET CHAIN"));
        assertTrue(csvText.contains("MẶT HÀNG CẢNH BÁO TỒN THẤP"));
    }

    private static byte[] buildReceiptImageBytes(String embeddedReceiptText) throws Exception {
        var out = new ByteArrayOutputStream();
        out.write(TINY_PNG);
        out.write('\n');
        out.write(embeddedReceiptText.getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static void waitUntil( java.util.function.BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(50);
        }
        assertTrue(condition.getAsBoolean(), "Hết thời gian chờ WatchService xử lý tệp ảnh trong incoming-receipts/");
    }
}
