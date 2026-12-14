package com.supermarket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.supermarket.domain.*;
import com.supermarket.repository.*;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm chứng cơ chế thay thế Gemini bằng Groq + Mistral Pixtral chuẩn OpenAI:
 * 1. Tự động chuyển đổi (failover) khi Groq gặp lỗi 503 sang Mistral cho Chat đa lượt.
 * 2. Nhận diện ảnh POS qua Mistral Pixtral trả đúng tồn kệ chi nhánh (không cộng gộp Kho Tổng) và cache SHA-256.
 * 3. Đọc phiếu giao hàng qua Mistral Pixtral JSON mode khi máy không bật Ollama.
 * 4. Dự báo nhu cầu 7 ngày gộp chuẩn theo SKU, không bị nhân bản dòng khi chuỗi có nhiều kho.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:cloud-ai-failover-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "app.jwt.secret=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
    "app.ai.ollama-enabled=false",
    "app.ai.watcher-enabled=false",
    "app.ai.groq-min-interval-ms=20",
    "app.ai.mistral-min-interval-ms=40"
})
@AutoConfigureMockMvc
class CloudAiFailoverAndConcurrencyTest {
    private static final byte[] SAMPLE_PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");

    private static HttpServer mockServer;
    private static final AtomicInteger groqCalls = new AtomicInteger();
    private static final AtomicInteger mistralCalls = new AtomicInteger();
    private static volatile boolean groqShouldFail = false;

    @DynamicPropertySource
    static void registerMockAiEndpoints(DynamicPropertyRegistry registry) throws Exception {
        Path tempRoot = Files.createTempDirectory("marketchain-cloud-ai-test-");
        registry.add("app.ai.receipts-incoming-dir", () -> tempRoot.resolve("incoming").toString());
        registry.add("app.ai.receipts-processed-dir", () -> tempRoot.resolve("processed").toString());
        registry.add("app.ai.receipts-failed-dir", () -> tempRoot.resolve("failed").toString());

        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.setExecutor(Executors.newCachedThreadPool());

        mockServer.createContext("/groq/chat/completions", exchange -> {
            int gCall = groqCalls.incrementAndGet();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (groqShouldFail) {
                respondJson(exchange, 503, "{\"error\":{\"message\":\"upstream overloaded\"}}");
                return;
            }
            if (body.contains("image_url")) {
                if (gCall == 2 && !body.contains("json_object")) {
                    // Giả lập lỗi 429 thoáng qua ở lần gọi Vision đầu tiên để kiểm chứng Retry backoff tự động
                    respondJson(exchange, 429, "{\"error\":{\"message\":\"Rate limit\"}}");
                    return;
                }
                if (body.contains("json_object")) {
                    String receiptJson = "{\\\"supplierName\\\":\\\"Vinamilk\\\",\\\"lines\\\":[{\\\"code\\\":\\\"8935001234567\\\",\\\"rawName\\\":\\\"Sữa chua uống Probi\\\",\\\"quantity\\\":12,\\\"unitCost\\\":21000}]}";
                    respondOpenAiContent(exchange, receiptJson);
                    return;
                }
                respondOpenAiContent(exchange, "8935001234567\\nNhận diện lốc sữa chua uống Probi qua Groq Qwen3.8 Vision.");
                return;
            }
            respondOpenAiContent(exchange, "Doanh thu từ Groq siêu tốc ổn định.");
        });

        mockServer.createContext("/mistral/chat/completions", exchange -> {
            int callNo = mistralCalls.incrementAndGet();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (callNo == 1 && body.contains("image_url") && !body.contains("json_object")) {
                // Giả lập lỗi 429 thoáng qua ở lần đầu để kiểm chứng Retry backoff tự động
                respondJson(exchange, 429, "{\"message\":\"Rate limit 1 RPS\"}");
                return;
            }
            if (body.contains("json_object")) {
                String receiptJson = "{\\\"supplierName\\\":\\\"Vinamilk\\\",\\\"lines\\\":[{\\\"code\\\":\\\"8935001234567\\\",\\\"rawName\\\":\\\"Sữa chua uống Probi\\\",\\\"quantity\\\":12,\\\"unitCost\\\":21000}]}";
                respondOpenAiContent(exchange, receiptJson);
                return;
            }
            if (body.contains("image_url")) {
                respondOpenAiContent(exchange, "8935001234567\\nNhận diện lốc sữa chua uống Probi qua Mistral Pixtral.");
                return;
            }
            respondOpenAiContent(exchange, "Phản hồi dự phòng từ Mistral khi Groq bận.");
        });

        mockServer.start();
        int port = mockServer.getAddress().getPort();
        registry.add("app.ai.groq-api-key", () -> "gsk_test_key");
        registry.add("app.ai.groq-base-url", () -> "http://127.0.0.1:" + port + "/groq");
        registry.add("app.ai.mistral-api-key", () -> "mistral_test_key");
        registry.add("app.ai.mistral-base-url", () -> "http://127.0.0.1:" + port + "/mistral");
    }

    @AfterAll
    static void stopMockServer() {
        if (mockServer != null) mockServer.stop(0);
    }

    private static void respondOpenAiContent(HttpExchange exchange, String content) throws IOException {
        respondJson(exchange, 200, "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\"}}]}");
    }

    private static void respondJson(HttpExchange exchange, int status, String jsonBody) throws IOException {
        byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        if (status == 429) exchange.getResponseHeaders().set("Retry-After", "1");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountRepository accounts;
    @Autowired EmployeeRepository employees;
    @Autowired ReceiptIngestionRepository ingestions;
    @Autowired ReceiptIngestionLineRepository ingestionLines;
    @Autowired PasswordEncoder encoder;

    @BeforeEach
    void setup() {
        groqCalls.set(0);
        mistralCalls.set(0);
        groqShouldFail = false;
        ingestionLines.deleteAll();
        ingestions.deleteAll();
        accounts.deleteAll();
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

    @Test
    void groqMistralFailoverRetryCacheWarehouseScopedVisionAndDeduplicatedForecast() throws Exception {
        String manager = login("manager", "ManagerPass123!");
        String staff = login("staff", "StaffPass123!");

        // 1. Kiểm tra /api/pos/ai/status phản ánh cả GROQ và MISTRAL
        mvc.perform(get("/api/pos/ai/status").header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cloudConfigured").value(true))
                .andExpect(jsonPath("$.activeProviders[0]").value("GROQ"))
                .andExpect(jsonPath("$.activeProviders[1]").value("MISTRAL"));

        // 2. Chat bình thường đi qua GROQ; khi GROQ lỗi 503 tự động failover sang MISTRAL không làm gián đoạn
        mvc.perform(post("/api/management/ai/chat")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "question", "Doanh thu hôm nay thế nào?",
                                "history", List.of(Map.of("role", "user", "text", "Xin chào"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("GROQ"));

        groqShouldFail = true;
        mvc.perform(post("/api/management/ai/chat")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("question", "Còn tồn kho thì sao?"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("MISTRAL"))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("Mistral")));

        // 3. Tạo 2 kho (KHO-TONG = 50 lốc, CH-Q1 = 3 lốc) để kiểm chứng nhận diện ảnh POS lọc đúng tồn kho chi nhánh & dự báo không trùng lặp
        long centralId = json.readTree(mvc.perform(post("/api/management/warehouses")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "KHO-TONG", "name", "Kho Tổng", "type", "CENTRAL"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        long q1Id = json.readTree(mvc.perform(post("/api/management/warehouses")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "CH-Q1", "name", "Cửa hàng Quận 1", "type", "RETAIL"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        mvc.perform(post("/api/management/suppliers")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Công ty Vinamilk"))))
                .andExpect(status().isOk());

        String barcode = "8935001234567";
        mvc.perform(post("/api/management/products")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "Sữa chua uống Probi",
                                "active", true,
                                "skus", List.of(Map.of("code", barcode, "variant", "Lốc 5 chai", "unit", "lốc", "unitPrice", 28000, "vatRate", 8))))))
                .andExpect(status().isNoContent());

        long skuId = json.readTree(mvc.perform(get("/api/pos/skus/by-code/" + barcode)
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        mvc.perform(post("/api/management/imports")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("warehouseId", centralId,
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 50, "unitCost", 20000))))))
                .andExpect(status().isOk());

        mvc.perform(post("/api/management/imports")
                        .header("Authorization", "Bearer " + manager).contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("warehouseId", q1Id,
                                "lines", List.of(Map.of("skuId", skuId, "quantity", 3, "unitCost", 20000))))))
                .andExpect(status().isOk());

        // Nhận diện ảnh POS tại CH-Q1: lần đầu dính 429 giả lập -> tự Retry thành công, trả về đúng tồn CH-Q1 = 3 (không phải 53)
        mistralCalls.set(0);
        var posPhoto = new MockMultipartFile("image", "probi.png", "image/png", SAMPLE_PNG);
        mvc.perform(multipart("/api/pos/ai/recognize-product")
                        .file(posPhoto)
                        .param("warehouseId", String.valueOf(q1Id))
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("MISTRAL_PIXTRAL"))
                .andExpect(jsonPath("$.matches[0].code").value(barcode))
                .andExpect(jsonPath("$.matches[0].stock").value(3));
        int callsAfterFirstVision = mistralCalls.get();
        assertEquals(2, callsAfterFirstVision, "Phải tự động retry 1 lần sau lỗi 429 thoáng qua");

        // Gửi lại đúng bức ảnh đó lần 2 -> lấy tức thì từ Cache SHA-256, không gọi thêm HTTP tới Mistral
        mvc.perform(multipart("/api/pos/ai/recognize-product")
                        .file(posPhoto)
                        .param("warehouseId", String.valueOf(q1Id))
                        .header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matches[0].stock").value(3));
        assertEquals(callsAfterFirstVision, mistralCalls.get(), "Ảnh trùng trong 15 phút phải trúng cache SHA-256");

        // 4. Upload phiếu giao hàng khi Ollama tắt -> Mistral Pixtral đọc JSON chính xác (engineUsed = MISTRAL_PIXTRAL)
        byte[] distinctReceiptImg = new byte[SAMPLE_PNG.length + 1];
        System.arraycopy(SAMPLE_PNG, 0, distinctReceiptImg, 0, SAMPLE_PNG.length);
        distinctReceiptImg[SAMPLE_PNG.length] = 0x2A;
        var receiptPhoto = new MockMultipartFile("image", "phieu_vinamilk.png", "image/png", distinctReceiptImg);
        mvc.perform(multipart("/api/management/receipt-ingestions/upload")
                        .file(receiptPhoto)
                        .param("warehouseId", String.valueOf(centralId))
                        .header("Authorization", "Bearer " + manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.ingestion.engineUsed").value("MISTRAL_PIXTRAL"))
                .andExpect(jsonPath("$.ingestion.lines[0].matchedSkuId").value(skuId))
                .andExpect(jsonPath("$.ingestion.lines[0].quantity").value(12))
                .andExpect(jsonPath("$.ingestion.lines[0].unitCost").value(21000));

        // 5. Dự báo nhu cầu 7 ngày không bị trùng lặp dòng theo từng kho
        var chainForecast = json.readTree(mvc.perform(get("/api/management/reports/forecast")
                        .header("Authorization", "Bearer " + manager))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long matchingRows = 0;
        int summedStock = 0;
        for (var row : chainForecast) {
            if (row.get("skuId").asLong() == skuId) {
                matchingRows++;
                summedStock = row.get("currentStock").asInt();
            }
        }
        assertEquals(1, matchingRows, "Mỗi mã SKU chỉ được xuất hiện 1 dòng duy nhất trên bảng dự báo");
        assertEquals(53, summedStock, "Dự báo toàn chuỗi phải gộp tổng tồn 50 + 3 = 53");

        var q1Forecast = json.readTree(mvc.perform(get("/api/management/reports/forecast")
                        .param("warehouseId", String.valueOf(q1Id))
                        .header("Authorization", "Bearer " + manager))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(1, q1Forecast.size());
        assertEquals(3, q1Forecast.get(0).get("currentStock").asInt());
    }
}
