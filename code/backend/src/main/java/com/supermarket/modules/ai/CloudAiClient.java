package com.supermarket.modules.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supermarket.common.ApiException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Bộ kết nối AI chuẩn OpenAI-compatible thay thế hoàn toàn Gemini API:
 * - Luồng Chat số liệu: ưu tiên Groq (tốc độ < 1s, tự hạ cấp model 70B -> 8B nếu chạm trần TPM), dự phòng sang Mistral.
 * - Luồng Vision (nhận diện ảnh POS & đọc phiếu giao hàng): ưu tiên Mistral Pixtral, dự phòng sang Groq Vision.
 * - Tích hợp hàng đợi công bằng (Semaphore + giãn nhịp min-interval), tự động Retry backoff khi gặp 429/5xx
 *   và bộ nhớ đệm SHA-256 ngắn hạn để nhiều nhân viên thao tác đồng thời không bị nghẽn.
 */
@Component
public class CloudAiClient {
    private static final Logger log = LoggerFactory.getLogger(CloudAiClient.class);
    private static final String GROQ_FALLBACK_CHAT_MODEL = "openai/gpt-oss-20b";
    private static final long VISION_CACHE_TTL_SECONDS = 900L; // 15 phút
    private static final int VISION_CACHE_MAX_ENTRIES = 128;

    public record ChatTurn(String role, String text) {}
    public record AiReply(String text, String provider) {}
    private record CachedReply(AiReply reply, Instant expiresAt) {}

    private static final class ProviderGate {
        final Semaphore semaphore = new Semaphore(1, true);
        final long minIntervalMs;
        long nextAllowedAtMs = 0L;
        volatile long disabledUntilMs = 0L;

        ProviderGate(long minIntervalMs) {
            this.minIntervalMs = Math.max(0L, minIntervalMs);
        }

        boolean isTemporarilyDisabled() {
            return System.currentTimeMillis() < disabledUntilMs;
        }
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final ObjectMapper json;

    private final String groqApiKey;
    private final String groqBaseUrl;
    private final String groqChatModel;
    private final String groqVisionModel;

    private final String mistralApiKey;
    private final String mistralBaseUrl;
    private final String mistralChatModel;
    private final String mistralVisionModel;

    private final ProviderGate groqGate;
    private final ProviderGate mistralGate;
    private final ConcurrentHashMap<String, CachedReply> visionCache = new ConcurrentHashMap<>();

    public CloudAiClient(
            ObjectMapper json,
            @Value("${app.ai.groq-api-key:}") String groqApiKey,
            @Value("${app.ai.groq-base-url:https://api.groq.com/openai/v1}") String groqBaseUrl,
            @Value("${app.ai.groq-chat-model:openai/gpt-oss-120b}") String groqChatModel,
            @Value("${app.ai.groq-vision-model:qwen/qwen3.8-27b}") String groqVisionModel,
            @Value("${app.ai.mistral-api-key:}") String mistralApiKey,
            @Value("${app.ai.mistral-base-url:https://api.mistral.ai/v1}") String mistralBaseUrl,
            @Value("${app.ai.mistral-chat-model:mistral-small-latest}") String mistralChatModel,
            @Value("${app.ai.mistral-vision-model:mistral-small-latest}") String mistralVisionModel,
            @Value("${app.ai.groq-min-interval-ms:250}") long groqMinIntervalMs,
            @Value("${app.ai.mistral-min-interval-ms:1100}") long mistralMinIntervalMs) {
        this.json = json;
        this.groqApiKey = clean(groqApiKey);
        this.groqBaseUrl = trimSlash(cleanOrDefault(groqBaseUrl, "https://api.groq.com/openai/v1"));
        this.groqChatModel = cleanOrDefault(groqChatModel, "openai/gpt-oss-120b");
        this.groqVisionModel = cleanOrDefault(groqVisionModel, "qwen/qwen3.8-27b");

        this.mistralApiKey = clean(mistralApiKey);
        this.mistralBaseUrl = trimSlash(cleanOrDefault(mistralBaseUrl, "https://api.mistral.ai/v1"));
        this.mistralChatModel = cleanOrDefault(mistralChatModel, "mistral-small-latest");
        this.mistralVisionModel = cleanOrDefault(mistralVisionModel, "mistral-small-latest");

        this.groqGate = new ProviderGate(groqMinIntervalMs);
        this.mistralGate = new ProviderGate(mistralMinIntervalMs);
    }

    public boolean isGroqConfigured() { return !groqApiKey.isEmpty(); }
    public boolean isMistralConfigured() { return !mistralApiKey.isEmpty(); }
    public boolean hasChat() { return isGroqConfigured() || isMistralConfigured(); }
    public boolean hasVision() { return isMistralConfigured() || isGroqConfigured(); }

    public List<String> activeProviders() {
        var list = new ArrayList<String>(2);
        if (isGroqConfigured()) list.add("GROQ");
        if (isMistralConfigured()) list.add("MISTRAL");
        return List.copyOf(list);
    }

    public String primaryChatModel() {
        if (isGroqConfigured()) return "groq:" + groqChatModel;
        if (isMistralConfigured()) return "mistral:" + mistralChatModel;
        return "local-analytics";
    }

    public String primaryVisionModel() {
        if (isGroqConfigured()) return "groq:" + groqVisionModel;
        if (isMistralConfigured()) return "mistral:" + mistralVisionModel;
        return "none";
    }

    /** Hỏi đáp số liệu: Groq (70B -> 8B) -> dự phòng sang Mistral. */
    public AiReply generateChat(String systemInstruction, List<ChatTurn> history, String userPrompt) {
        if (!hasChat()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Chưa cấu hình GROQ_API_KEY hoặc MISTRAL_API_KEY.");
        }
        var messages = new ArrayList<Map<String, Object>>();
        if (systemInstruction != null && !systemInstruction.isBlank()) {
            messages.add(Map.of("role", "system", "content", systemInstruction));
        }
        if (history != null) {
            int start = Math.max(0, history.size() - 6);
            for (int i = start; i < history.size(); i++) {
                var turn = history.get(i);
                if (turn == null || turn.text() == null || turn.text().isBlank()) continue;
                String role = "assistant".equalsIgnoreCase(turn.role()) ? "assistant" : "user";
                messages.add(Map.of("role", role, "content", truncate(turn.text().trim(), 1200)));
            }
        }
        messages.add(Map.of("role", "user", "content", userPrompt));

        ApiException lastError = null;
        if (isGroqConfigured()) {
            try {
                String reply = callWithGateAndRetry("Groq", groqGate, groqBaseUrl, groqApiKey,
                        groqChatModel, messages, false, 0.2);
                return new AiReply(reply, "GROQ");
            } catch (ApiException e) {
                lastError = e;
                if (!GROQ_FALLBACK_CHAT_MODEL.equalsIgnoreCase(groqChatModel)) {
                    try {
                        String fastReply = callWithGateAndRetry("Groq-Instant", groqGate, groqBaseUrl, groqApiKey,
                                GROQ_FALLBACK_CHAT_MODEL, messages, false, 0.2);
                        return new AiReply(fastReply, "GROQ");
                    } catch (ApiException e2) {
                        lastError = e2;
                    }
                }
                log.warn("Groq chat tạm gián đoạn, chuyển sang kênh dự phòng: {}", e.getMessage());
            }
        }
        if (isMistralConfigured() && !mistralGate.isTemporarilyDisabled()) {
            try {
                String reply = callWithGateAndRetry("Mistral", mistralGate, mistralBaseUrl, mistralApiKey,
                        mistralChatModel, messages, false, 0.2);
                return new AiReply(reply, "MISTRAL");
            } catch (ApiException e) {
                lastError = e;
            }
        }
        throw lastError != null ? lastError
                : new ApiException(HttpStatus.BAD_GATEWAY, "Không kết nối được dịch vụ AI.");
    }

    /** Nhận diện ảnh (POS hoặc Phiếu giao hàng): Cache SHA-256 -> Mistral Pixtral -> Groq Vision. */
    public AiReply generateVision(String prompt, String mimeType, byte[] imageBytes, boolean jsonMode) {
        if (!hasVision()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Chưa cấu hình MISTRAL_API_KEY (hoặc GROQ_API_KEY) cho tính năng nhận diện ảnh.");
        }
        if (imageBytes == null || imageBytes.length == 0) {
            throw ApiException.badRequest("Dữ liệu ảnh trống.");
        }

        String cacheKey = sha256(imageBytes, prompt, jsonMode);
        var cached = getCachedVision(cacheKey);
        if (cached != null) {
            return cached;
        }

        String base64 = Base64.getEncoder().encodeToString(imageBytes);
        String dataUrl = "data:" + (mimeType == null || mimeType.isBlank() ? "image/jpeg" : mimeType)
                + ";base64," + base64;

        List<Map<String, Object>> contentParts = List.of(
                Map.of("type", "text", "text", prompt),
                Map.of("type", "image_url", "image_url", Map.of("url", dataUrl))
        );
        List<Map<String, Object>> messages = List.of(Map.of("role", "user", "content", contentParts));

        ApiException lastError = null;
        if (isGroqConfigured()) {
            try {
                String text = callWithGateAndRetry("Groq Vision", groqGate, groqBaseUrl, groqApiKey,
                        groqVisionModel, messages, jsonMode, 0.1);
                var reply = new AiReply(OllamaClient.stripCodeFence(text), "GROQ_VISION");
                putCachedVision(cacheKey, reply);
                return reply;
            } catch (ApiException e) {
                lastError = e;
                log.warn("Groq Vision tạm gián đoạn, thử kênh dự phòng: {}", e.getMessage());
            }
        }
        if (isMistralConfigured() && !mistralGate.isTemporarilyDisabled()) {
            try {
                String text = callWithGateAndRetry("Mistral Vision", mistralGate, mistralBaseUrl, mistralApiKey,
                        mistralVisionModel, messages, jsonMode, 0.1);
                var reply = new AiReply(OllamaClient.stripCodeFence(text), "MISTRAL_PIXTRAL");
                putCachedVision(cacheKey, reply);
                return reply;
            } catch (ApiException e) {
                lastError = e;
            }
        }
        throw lastError != null ? lastError
                : new ApiException(HttpStatus.BAD_GATEWAY, "Không kết nối được dịch vụ nhận diện ảnh AI.");
    }

    private String callWithGateAndRetry(String providerLabel, ProviderGate gate, String baseUrl, String apiKey,
                                        String model, List<Map<String, Object>> messages,
                                        boolean jsonMode, double temperature) {
        boolean acquired = false;
        try {
            acquired = gate.semaphore.tryAcquire(25, TimeUnit.SECONDS);
            if (!acquired) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                        "Hệ thống AI đang xử lý nhiều yêu cầu đồng thời, vui lòng thử lại sau vài giây.");
            }
            int maxAttempts = 2;
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                long now = System.currentTimeMillis();
                long waitMs = gate.nextAllowedAtMs - now;
                if (waitMs > 0) {
                    Thread.sleep(waitMs);
                }

                var body = new LinkedHashMap<String, Object>();
                body.put("model", model);
                body.put("messages", messages);
                body.put("temperature", temperature);
                if (jsonMode) {
                    body.put("response_format", Map.of("type", "json_object"));
                }

                var req = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                        .timeout(Duration.ofSeconds(28))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + apiKey)
                        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8))
                        .build();

                HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                gate.nextAllowedAtMs = System.currentTimeMillis() + gate.minIntervalMs;

                int code = res.statusCode();
                if (code >= 200 && code < 300) {
                    JsonNode root = json.readTree(res.body());
                    String text = extractMessageText(root.path("choices").path(0).path("message").path("content"));
                    if (!text.isEmpty()) return text;
                    throw new ApiException(HttpStatus.BAD_GATEWAY, providerLabel + " trả về phản hồi rỗng.");
                }

                boolean retryable = (code == 429 || code == 500 || code == 502 || code == 503 || code == 504);
                if (retryable && attempt < maxAttempts) {
                    long backoffMs = parseRetryAfterMs(res, 1400L * attempt);
                    gate.nextAllowedAtMs = Math.max(gate.nextAllowedAtMs, System.currentTimeMillis() + backoffMs);
                    continue;
                }
                if (code == 401 || code == 402 || code == 403) {
                    gate.disabledUntilMs = System.currentTimeMillis() + 600_000L; // tạm nghỉ 10 phút để đi thẳng kênh dự phòng
                    throw new ApiException(HttpStatus.BAD_GATEWAY,
                            providerLabel + " chưa kích hoạt gói API hoặc sai khóa (HTTP " + code + ").");
                }
                throw new ApiException(HttpStatus.BAD_GATEWAY,
                        providerLabel + " trả lỗi HTTP " + code + ".");
            }
            throw new ApiException(HttpStatus.BAD_GATEWAY, providerLabel + " tạm thời không phản hồi.");
        } catch (ApiException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Yêu cầu AI bị ngắt khi đang chờ hàng đợi.");
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY,
                    "Không kết nối được tới " + providerLabel + ". Vui lòng kiểm tra kết nối mạng.");
        } finally {
            if (acquired) {
                gate.semaphore.release();
            }
        }
    }

    private static String extractMessageText(JsonNode contentNode) {
        if (contentNode == null || contentNode.isMissingNode() || contentNode.isNull()) return "";
        String raw;
        if (contentNode.isTextual()) {
            raw = contentNode.asText("");
        } else if (contentNode.isArray()) {
            var sb = new StringBuilder();
            for (JsonNode part : contentNode) {
                if (part.isTextual()) sb.append(part.asText());
                else if (part.has("text") && !"thinking".equalsIgnoreCase(part.path("type").asText(""))) {
                    sb.append(part.path("text").asText(""));
                }
            }
            raw = sb.toString();
        } else {
            raw = contentNode.asText("");
        }
        return raw.replaceAll("(?s)<think>.*?</think>", "").trim();
    }

    private static long parseRetryAfterMs(HttpResponse<?> res, long fallbackMs) {
        return res.headers().firstValue("retry-after")
                .map(val -> {
                    try {
                        return Math.min(3500L, Math.max(500L, Long.parseLong(val.trim()) * 1000L));
                    } catch (NumberFormatException e) {
                        return fallbackMs;
                    }
                })
                .orElse(fallbackMs);
    }

    private AiReply getCachedVision(String key) {
        var entry = visionCache.get(key);
        if (entry == null) return null;
        if (!entry.expiresAt().isAfter(Instant.now())) {
            visionCache.remove(key, entry);
            return null;
        }
        return entry.reply();
    }

    private void putCachedVision(String key, AiReply reply) {
        var now = Instant.now();
        if (visionCache.size() >= VISION_CACHE_MAX_ENTRIES) {
            visionCache.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(now));
            if (visionCache.size() >= VISION_CACHE_MAX_ENTRIES) {
                var firstKey = visionCache.keys().nextElement();
                if (firstKey != null) visionCache.remove(firstKey);
            }
        }
        visionCache.put(key, new CachedReply(reply, now.plusSeconds(VISION_CACHE_TTL_SECONDS)));
    }

    private static String sha256(byte[] imageBytes, String prompt, boolean jsonMode) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            md.update(imageBytes);
            md.update((byte) (jsonMode ? 1 : 0));
            if (prompt != null) md.update(prompt.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return Integer.toHexString(Arrays.hashCode(imageBytes));
        }
    }

    private static String clean(String s) { return s == null ? "" : s.trim(); }
    private static String cleanOrDefault(String s, String def) {
        String c = clean(s);
        return c.isEmpty() ? def : c;
    }
    private static String trimSlash(String s) { return s.replaceAll("/+$", ""); }
    private static String truncate(String s, int max) { return s.length() <= max ? s : s.substring(0, max); }
}
