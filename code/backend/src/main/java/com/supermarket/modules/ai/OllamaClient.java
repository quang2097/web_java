package com.supermarket.modules.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Kết nối Ollama nội bộ (http://localhost:11434, mặc định model qwen2.5vl:3b) để đọc ảnh phiếu giao hàng
 * hoàn toàn trong mạng LAN, không gửi dữ liệu giá nhập ra đám mây bên ngoài (Quyết định 4A).
 */
@Component
public class OllamaClient {
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(1200))
            .build();
    private final ObjectMapper json;
    private final String baseUrl;
    private final String visionModel;
    private final String chatModel;
    private final boolean enabled;
    private final Duration timeout;

    public OllamaClient(ObjectMapper json,
                        @Value("${app.ai.ollama-base-url:http://localhost:11434}") String baseUrl,
                        @Value("${app.ai.ollama-vision-model:qwen2.5vl:3b}") String visionModel,
                        @Value("${app.ai.ollama-chat-model:qwen2.5:3b}") String chatModel,
                        @Value("${app.ai.ollama-timeout-seconds:75}") long timeoutSeconds,
                        @Value("${app.ai.ollama-enabled:true}") boolean enabled) {
        this.json = json;
        this.baseUrl = (baseUrl == null || baseUrl.isBlank() ? "http://localhost:11434" : baseUrl.trim())
                .replaceAll("/+$", "");
        this.visionModel = visionModel == null || visionModel.isBlank() ? "qwen2.5vl:3b" : visionModel.trim();
        this.chatModel = chatModel == null || chatModel.isBlank() ? this.visionModel : chatModel.trim();
        this.timeout = Duration.ofSeconds(Math.max(10L, timeoutSeconds));
        this.enabled = enabled;
    }

    public String visionModel() { return visionModel; }
    public String baseUrl() { return baseUrl; }

    public boolean isReachable() {
        if (!enabled) return false;
        try {
            var req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/tags"))
                    .timeout(Duration.ofMillis(1000))
                    .GET().build();
            var res = http.send(req, HttpResponse.BodyHandlers.ofString());
            return res.statusCode() >= 200 && res.statusCode() < 300;
        } catch (Exception e) {
            return false;
        }
    }

    /** Trả về chuỗi JSON do Qwen2.5-VL trích xuất từ ảnh, hoặc Optional.empty() nếu Ollama chưa bật / chưa tải model. */
    public Optional<String> extractReceiptJson(byte[] imageBytes, String catalogHint) {
        if (!enabled || imageBytes == null || imageBytes.length == 0) return Optional.empty();
        try {
            String base64 = Base64.getEncoder().encodeToString(imageBytes);
            String prompt = """
                    Bạn là bộ đọc phiếu giao hàng nhập kho siêu thị Việt Nam.
                    Hãy đọc ảnh phiếu giao hàng và CHỈ trả về JSON hợp lệ theo đúng cấu trúc:
                    {
                      "supplierName": "Tên nhà cung cấp trên phiếu hoặc chuỗi rỗng",
                      "lines": [
                        { "code": "Mã vạch nếu có hoặc rỗng", "rawName": "Tên mặt hàng trên phiếu", "quantity": 10, "unitCost": 26000 }
                      ]
                    }
                    Đơn giá unitCost là số nguyên VNĐ không có dấu chấm/phẩy phân cách nghìn.
                    Danh mục tham chiếu của siêu thị:
                    """ + (catalogHint == null ? "" : catalogHint);

            var message = new LinkedHashMap<String, Object>();
            message.put("role", "user");
            message.put("content", prompt);
            message.put("images", List.of(base64));

            var body = new LinkedHashMap<String, Object>();
            body.put("model", visionModel);
            body.put("stream", false);
            body.put("format", "json");
            body.put("options", Map.of("temperature", 0.1));
            body.put("messages", List.of(message));

            var req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/chat"))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            var res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() < 200 || res.statusCode() >= 300) return Optional.empty();

            JsonNode root = json.readTree(res.body());
            String content = root.path("message").path("content").asText("").trim();
            if (content.isEmpty()) return Optional.empty();
            return Optional.of(stripCodeFence(content));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** Nhận diện ảnh sản phẩm tại POS qua Ollama nội bộ khi không dùng Cloud API. */
    public Optional<String> generateVision(String prompt, byte[] imageBytes) {
        if (!enabled || imageBytes == null || imageBytes.length == 0 || !isReachable()) return Optional.empty();
        try {
            String base64 = Base64.getEncoder().encodeToString(imageBytes);
            var message = new LinkedHashMap<String, Object>();
            message.put("role", "user");
            message.put("content", prompt);
            message.put("images", List.of(base64));

            var body = new LinkedHashMap<String, Object>();
            body.put("model", visionModel);
            body.put("stream", false);
            body.put("options", Map.of("temperature", 0.1));
            body.put("messages", List.of(message));

            var req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/chat"))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            var res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() < 200 || res.statusCode() >= 300) return Optional.empty();
            String content = json.readTree(res.body()).path("message").path("content").asText("").trim();
            return content.isEmpty() ? Optional.empty() : Optional.of(content);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** Trả lời hỏi đáp số liệu qua Ollama nội bộ khi máy không cấu hình Cloud API. */
    public Optional<String> generateChat(String systemInstruction, String userPrompt) {
        if (!enabled || !isReachable()) return Optional.empty();
        try {
            var msgs = new ArrayList<Map<String, Object>>(2);
            if (systemInstruction != null && !systemInstruction.isBlank()) {
                msgs.add(Map.of("role", "system", "content", systemInstruction));
            }
            msgs.add(Map.of("role", "user", "content", userPrompt));

            var body = new LinkedHashMap<String, Object>();
            body.put("model", chatModel);
            body.put("stream", false);
            body.put("options", Map.of("temperature", 0.2));
            body.put("messages", msgs);

            var req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/chat"))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            var res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() < 200 || res.statusCode() >= 300) return Optional.empty();
            String content = json.readTree(res.body()).path("message").path("content").asText("").trim();
            return content.isEmpty() ? Optional.empty() : Optional.of(content);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    static String stripCodeFence(String raw) {
        String s = raw.trim();
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            if (nl > 0) s = s.substring(nl + 1);
            if (s.endsWith("```")) s = s.substring(0, s.length() - 3);
        }
        return s.trim();
    }
}
