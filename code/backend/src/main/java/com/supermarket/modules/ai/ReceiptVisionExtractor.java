package com.supermarket.modules.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supermarket.domain.Sku;
import com.supermarket.domain.Supplier;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Chuỗi nhận diện phiếu giao hàng 4 lớp ổn định:
 * 1. Ollama nội bộ (qwen2.5vl:3b, nếu đang chạy LAN) ->
 * 2. Mistral Pixtral / Groq Vision (chuẩn JSON, có hàng đợi chống 429) ->
 * 3. Tesseract OCR CLI (ưu tiên gói ngôn ngữ vie+eng) ->
 * 4. HeuristicReceiptParser thuần Java.
 */
@Component
public class ReceiptVisionExtractor {
    public static final String ENGINE_OLLAMA = "OLLAMA_QWEN_VL";
    public static final String ENGINE_MISTRAL = "MISTRAL_PIXTRAL";
    public static final String ENGINE_TESSERACT = "TESSERACT_OCR";
    public static final String ENGINE_HEURISTIC = "LOCAL_HEURISTIC";

    private static final Pattern PIPE_LINE = Pattern.compile(
            "^\\s*([A-Za-z0-9_-]{3,64})?\\s*\\|\\s*([^|]+?)\\s*\\|\\s*(\\d{1,5})\\s*\\|\\s*([0-9.,_]+)\\s*$");
    private static final Pattern INLINE_ITEM = Pattern.compile(
            "(?i)([A-Za-z0-9_-]{5,64})[\\s,:_-]+(?:x?(\\d{1,4})[\\s,:x_-]+)?([0-9]{4,9})");
    private static final Pattern PRINTABLE_RUN = Pattern.compile("[\\p{L}\\p{N}|:._,/\\- ]{6,}");

    private final OllamaClient ollama;
    private final CloudAiClient cloudAi;
    private final ObjectMapper json;
    private volatile Boolean tesseractAvailable;

    public ReceiptVisionExtractor(OllamaClient ollama, CloudAiClient cloudAi, ObjectMapper json) {
        this.ollama = ollama;
        this.cloudAi = cloudAi;
        this.json = json;
    }

    public record ExtractedLine(String codeHint, String rawName, int quantity, BigDecimal unitCost) {}
    public record ExtractedReceipt(String engineUsed, String supplierName, List<ExtractedLine> lines, String note) {}

    public ExtractedReceipt extract(Path imageFile, String originalFileName, byte[] bytes,
                                    List<Sku> catalogSkus, List<Supplier> suppliers) {
        String catalogHint = catalogSkus.stream().limit(40)
                .map(s -> s.code + " | " + (s.product.name + " " + s.variant).trim() + " | " + s.unit)
                .collect(Collectors.joining("\n"));

        // Lớp 1: Ollama Qwen2.5-VL nội bộ (nếu máy chủ có bật Ollama trong mạng LAN)
        var ollamaRaw = ollama.extractReceiptJson(bytes, catalogHint);
        if (ollamaRaw.isPresent()) {
            var parsed = parseJsonOutput(ENGINE_OLLAMA, ollamaRaw.get());
            if (parsed.isPresent() && !parsed.get().lines().isEmpty()) {
                return parsed.get();
            }
        }

        // Lớp 2: Mistral Pixtral / Groq Vision (chuẩn JSON, ổn định, không cần chạy model nặng trên máy)
        if (cloudAi.hasVision()) {
            try {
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
                        """ + catalogHint;
                String mime = detectMimeType(originalFileName);
                var cloudReply = cloudAi.generateVision(prompt, mime, bytes, true);
                var parsed = parseJsonOutput(cloudReply.provider(), cloudReply.text());
                if (parsed.isPresent() && !parsed.get().lines().isEmpty()) {
                    return parsed.get();
                }
            } catch (Exception ignored) {
                // Tự động chuyển tiếp xuống lớp OCR / Heuristic nếu mất mạng
            }
        }

        // Lớp 3: Tesseract OCR CLI (ưu tiên vie+eng cho hóa đơn tiếng Việt, tự hạ về eng nếu thiếu gói vie)
        var ocrText = runTesseractIfAvailable(imageFile);
        if (ocrText.isPresent()) {
            var parsed = parseStructuredText(ENGINE_TESSERACT, ocrText.get(), originalFileName, catalogSkus, suppliers);
            if (!parsed.lines().isEmpty()) {
                return parsed;
            }
        }

        // Lớp 4: HeuristicReceiptParser thuần Java (đọc text nhúng/tên tệp hoặc sinh dòng gợi ý nháp an toàn)
        return parseHeuristic(originalFileName, bytes, catalogSkus, suppliers);
    }

    private static String detectMimeType(String fileName) {
        if (fileName == null) return "image/jpeg";
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    private Optional<ExtractedReceipt> parseJsonOutput(String engine, String rawJson) {
        try {
            JsonNode root = json.readTree(rawJson);
            String supplier = root.path("supplierName").asText("").trim();
            var list = new ArrayList<ExtractedLine>();
            JsonNode arr = root.path("lines");
            if (arr.isArray()) {
                for (JsonNode item : arr) {
                    String code = item.path("code").asText("").trim();
                    String name = item.path("rawName").asText(item.path("name").asText("")).trim();
                    int qty = Math.max(1, item.path("quantity").asInt(item.path("qty").asInt(1)));
                    BigDecimal cost = parseMoney(item.path("unitCost").asText(item.path("price").asText("0")));
                    if (!name.isEmpty() || !code.isEmpty()) {
                        list.add(new ExtractedLine(code.isEmpty() ? null : code,
                                name.isEmpty() ? code : name, qty, cost));
                    }
                }
            }
            return Optional.of(new ExtractedReceipt(engine, supplier.isEmpty() ? null : supplier, list, null));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private Optional<String> runTesseractIfAvailable(Path imageFile) {
        if (imageFile == null) return Optional.empty();
        if (Boolean.FALSE.equals(tesseractAvailable)) return Optional.empty();
        var vieResult = runTesseractWithLang(imageFile, "vie+eng");
        if (vieResult.isPresent()) return vieResult;
        if (Boolean.FALSE.equals(tesseractAvailable)) return Optional.empty();
        return runTesseractWithLang(imageFile, "eng");
    }

    private Optional<String> runTesseractWithLang(Path imageFile, String lang) {
        try {
            var pb = new ProcessBuilder("tesseract", imageFile.toAbsolutePath().toString(), "stdout", "-l", lang);
            pb.redirectErrorStream(false);
            var proc = pb.start();
            boolean finished = proc.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                return Optional.empty();
            }
            tesseractAvailable = true;
            if (proc.exitValue() != 0) return Optional.empty();
            String text = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            return text.isEmpty() ? Optional.empty() : Optional.of(text);
        } catch (IOException e) {
            tesseractAvailable = false;
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private ExtractedReceipt parseHeuristic(String fileName, byte[] bytes,
                                            List<Sku> catalogSkus, List<Supplier> suppliers) {
        String embedded = extractPrintableText(bytes);
        var fromText = parseStructuredText(ENGINE_HEURISTIC, embedded, fileName, catalogSkus, suppliers);
        if (!fromText.lines().isEmpty()) {
            return fromText;
        }

        String supplier = detectSupplierName(fileName + " " + embedded, suppliers);
        var fallbackLines = new ArrayList<ExtractedLine>();
        String normFile = normalize(fileName);
        for (var s : catalogSkus) {
            String fullName = (s.product.name + " " + s.variant).trim();
            if (normFile.contains(normalize(s.code)) || tokenOverlap(normFile, normalize(s.product.name)) >= 0.5) {
                BigDecimal estCost = s.unitPrice.multiply(new BigDecimal("0.80")).setScale(0, RoundingMode.HALF_UP);
                fallbackLines.add(new ExtractedLine(s.code, fullName, 10, estCost));
            }
        }
        if (fallbackLines.isEmpty() && !catalogSkus.isEmpty()) {
            var first = catalogSkus.get(0);
            BigDecimal estCost = first.unitPrice.multiply(new BigDecimal("0.80")).setScale(0, RoundingMode.HALF_UP);
            fallbackLines.add(new ExtractedLine(null,
                    "Mặt hàng trên ảnh " + fileName + " (gợi ý: " + first.product.name + ")", 10, estCost));
        }
        String note = "Chưa cấu hình MISTRAL_API_KEY hoặc bật Ollama Qwen2.5-VL; đã tạo phiếu nháp để Quản lý đối chiếu ảnh và xác nhận trước khi duyệt.";
        return new ExtractedReceipt(ENGINE_HEURISTIC, supplier, fallbackLines, note);
    }

    ExtractedReceipt parseStructuredText(String engine, String rawText, String fileName,
                                         List<Sku> catalogSkus, List<Supplier> suppliers) {
        String combined = (rawText == null ? "" : rawText) + "\n" + (fileName == null ? "" : fileName);
        String supplier = null;
        var lines = new ArrayList<ExtractedLine>();
        var byCode = catalogSkus.stream()
                .collect(Collectors.toMap(s -> s.code.toLowerCase(Locale.ROOT), s -> s, (a, b) -> a));

        for (String rawLine : combined.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.startsWith("supplier:") || lower.startsWith("ncc:") || lower.startsWith("nha cung cap:")) {
                int idx = line.indexOf(':');
                if (idx >= 0 && idx + 1 < line.length()) {
                    supplier = line.substring(idx + 1).trim();
                }
                continue;
            }
            var pm = PIPE_LINE.matcher(line);
            if (pm.matches()) {
                String code = pm.group(1) == null || pm.group(1).isBlank() ? null : pm.group(1).trim();
                String name = pm.group(2).trim();
                int qty = Math.max(1, Integer.parseInt(pm.group(3)));
                BigDecimal cost = parseMoney(pm.group(4));
                lines.add(new ExtractedLine(code, name, qty, cost));
                continue;
            }
            var im = INLINE_ITEM.matcher(line);
            while (im.find()) {
                String token = im.group(1);
                var matched = byCode.get(token.toLowerCase(Locale.ROOT));
                if (matched != null) {
                    int qty = im.group(2) == null ? 10 : Math.max(1, Integer.parseInt(im.group(2)));
                    BigDecimal cost = parseMoney(im.group(3));
                    String fullName = (matched.product.name + " " + matched.variant).trim();
                    lines.add(new ExtractedLine(matched.code, fullName, qty, cost));
                }
            }
        }
        if (supplier == null || supplier.isBlank()) {
            supplier = detectSupplierName(combined, suppliers);
        }
        return new ExtractedReceipt(engine, supplier, lines, null);
    }

    private static String extractPrintableText(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        String decoded = new String(bytes, StandardCharsets.UTF_8);
        var sb = new StringBuilder();
        for (String line : decoded.split("\\R")) {
            var m = PRINTABLE_RUN.matcher(line);
            while (m.find()) {
                String chunk = m.group().trim();
                if (chunk.length() >= 6) sb.append(chunk).append('\n');
            }
        }
        return sb.toString();
    }

    private static String detectSupplierName(String text, List<Supplier> suppliers) {
        String norm = normalize(text);
        if (norm.isEmpty()) return null;
        Supplier best = null;
        double bestScore = 0.0;
        for (var s : suppliers) {
            double score = tokenOverlap(norm, normalize(s.name));
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return bestScore >= 0.34 && best != null ? best.name : null;
    }

    private static BigDecimal parseMoney(String raw) {
        if (raw == null) return BigDecimal.ZERO;
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return BigDecimal.ZERO;
        return new BigDecimal(digits);
    }

    public static String normalize(String text) {
        if (text == null || text.isBlank()) return "";
        String nfd = Normalizer.normalize(text.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }

    public static double tokenOverlap(String textA, String textB) {
        if (textA.isEmpty() || textB.isEmpty()) return 0.0;
        if (textA.contains(textB) || textB.contains(textA)) return 0.9;
        var setA = Arrays.stream(textA.split("\\s+")).filter(t -> t.length() >= 2).collect(Collectors.toSet());
        var setB = Arrays.stream(textB.split("\\s+")).filter(t -> t.length() >= 2).collect(Collectors.toSet());
        if (setA.isEmpty() || setB.isEmpty()) return 0.0;
        long common = setB.stream().filter(setA::contains).count();
        return (double) common / (double) Math.min(setA.size(), setB.size());
    }
}
