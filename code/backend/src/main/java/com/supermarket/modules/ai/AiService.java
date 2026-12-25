package com.supermarket.modules.ai;

import com.supermarket.common.ApiException;
import com.supermarket.domain.Inventory;
import com.supermarket.modules.catalog.CatalogService;
import com.supermarket.modules.catalog.CatalogViews.SkuView;
import com.supermarket.modules.report.ReportService;
import com.supermarket.modules.stock.StockService;
import com.supermarket.repository.InventoryRepository;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AiService {
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final Pattern CODE_PATTERN = Pattern.compile("[A-Za-z0-9_-]{3,64}");
    private static final int MAX_VISION_CATALOG_ITEMS = 160;
    private static final DateTimeFormatter VN_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final CloudAiClient cloudAi;
    private final OllamaClient ollama;
    private final CatalogService catalog;
    private final ReportService reports;
    private final InventoryRepository inventory;
    private final StockService stock;

    public AiService(CloudAiClient cloudAi, OllamaClient ollama, CatalogService catalog,
                     ReportService reports, InventoryRepository inventory, StockService stock) {
        this.cloudAi = cloudAi;
        this.ollama = ollama;
        this.catalog = catalog;
        this.reports = reports;
        this.inventory = inventory;
        this.stock = stock;
    }

    public record AiStatus(
            boolean cloudConfigured,
            List<String> activeProviders,
            String chatModel,
            String visionModel,
            boolean ollamaReachable,
            String ollamaVisionModel) {}

    public record RecognitionResult(List<SkuView> matches, String rawExplanation, String provider) {}
    public record ChatAnswer(String answer, String mode) {}

    public AiStatus status() {
        return new AiStatus(
                cloudAi.hasChat() || cloudAi.hasVision(),
                cloudAi.activeProviders(),
                cloudAi.primaryChatModel(),
                cloudAi.primaryVisionModel(),
                ollama.isReachable(),
                ollama.visionModel());
    }

    /**
     * AI-1 (Nhận diện sản phẩm tại quầy POS): khi mã vạch bị rách/mờ hoặc hàng tươi sống không dán tem,
     * thu ngân chụp ảnh -> Mistral Pixtral (hoặc Groq Vision / Ollama nội bộ) đối chiếu danh mục của đúng chi nhánh đang bán.
     */
    public RecognitionResult recognizeProduct(MultipartFile image, Long warehouseId) {
        if (image == null || image.isEmpty()) {
            throw ApiException.badRequest("Vui lòng chọn hoặc chụp một ảnh sản phẩm.");
        }
        String type = Optional.ofNullable(image.getContentType()).orElse("").toLowerCase(Locale.ROOT);
        if (!IMAGE_TYPES.contains(type)) {
            throw ApiException.badRequest("Chỉ hỗ trợ ảnh JPEG, PNG hoặc WEBP.");
        }
        var active = catalog.allActiveSkus(warehouseId);
        if (active.isEmpty()) {
            return new RecognitionResult(List.of(), "Chưa có sản phẩm nào trong hệ thống.", "NONE");
        }

        var catalogLines = active.stream()
                .limit(MAX_VISION_CATALOG_ITEMS)
                .map(s -> s.code() + " | " + s.displayName() + " | " + (s.categoryName() == null ? "" : s.categoryName()))
                .collect(Collectors.joining("\n"));
        var prompt = """
                Bạn là hệ thống nhận diện hàng hoá tại quầy thu ngân siêu thị.
                Quan sát ảnh và chọn tối đa 3 mặt hàng khớp nhất trong danh sách dưới đây.
                Dòng đầu tiên: CHỈ ghi các mã CODE cách nhau bởi dấu phẩy (ví dụ: 8934563138165,8934588012112), hoặc NONE nếu không khớp.
                Dòng thứ hai: giải thích ngắn gọn bằng tiếng Việt bạn nhìn thấy gì trong ảnh.
                Danh sách mặt hàng (CODE | Tên | Danh mục):
                """ + catalogLines;

        byte[] bytes;
        try {
            bytes = image.getBytes();
        } catch (Exception e) {
            throw ApiException.badRequest("Không đọc được file ảnh.");
        }

        String reply = null;
        String provider = null;
        ApiException cloudError = null;

        if (cloudAi.hasVision()) {
            try {
                var cloudReply = cloudAi.generateVision(prompt, type, bytes, false);
                reply = cloudReply.text();
                provider = cloudReply.provider();
            } catch (ApiException e) {
                cloudError = e;
            }
        }

        if (reply == null) {
            var localVision = ollama.generateVision(prompt, bytes);
            if (localVision.isPresent()) {
                reply = localVision.get();
                provider = "OLLAMA";
            }
        }

        if (reply == null) {
            if (cloudError != null) throw cloudError;
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Ảnh không có mã vạch đọc trực tiếp được và chưa bật AI nhận diện hình ảnh. "
                            + "Hãy cấu hình MISTRAL_API_KEY trong code/.env (hoặc bật Ollama qwen2.5vl:3b).");
        }

        var lines = reply.split("\\R", 2);
        var byCode = active.stream().collect(Collectors.toMap(
                s -> s.code().toUpperCase(Locale.ROOT), s -> s, (a, b) -> a));
        var matches = new ArrayList<SkuView>();
        var m = CODE_PATTERN.matcher(lines[0]);
        while (m.find() && matches.size() < 3) {
            var token = m.group().toUpperCase(Locale.ROOT);
            if ("NONE".equals(token)) break;
            var sku = byCode.get(token);
            if (sku != null && !matches.contains(sku)) matches.add(sku);
        }
        String explanation = lines.length > 1 ? lines[1].trim() : reply;
        return new RecognitionResult(matches, explanation, provider);
    }

    /**
     * AI-2 & AI-3: Trợ lý hỏi đáp số liệu kinh doanh, dự báo nhập hàng và gợi ý điều chuyển kho giữa chi nhánh.
     * Chuỗi tự động chuyển đổi: Groq (<1s) -> Mistral -> Ollama nội bộ -> Bộ phân tích Java LOCAL (không bao giờ sập).
     */
    public ChatAnswer ask(String question) {
        return ask(question, List.of());
    }

    public ChatAnswer ask(String question, List<CloudAiClient.ChatTurn> history) {
        if (question == null || question.isBlank()) {
            throw ApiException.badRequest("Vui lòng nhập câu hỏi.");
        }
        var s = reports.summary(14);
        var fc = reports.forecast();
        var transfers = reports.transferSuggestions();
        var allInv = inventory.findAllDetailed();
        var activeSkus = catalog.allActiveSkus(null);
        var recentImports = stock.recentImports();
        var recentTransfers = stock.recentTransfers();
        var context = buildDataSnapshot(s, fc, transfers, allInv, activeSkus, recentImports, recentTransfers);

        var sys = """
                Bạn là trợ lý phân tích dữ liệu của Hệ thống Chuỗi Siêu thị Market Chain.
                CHỈ sử dụng số liệu trong phần DỮ LIỆU HỆ THỐNG dưới đây; không tự bịa số.
                Trả lời ngắn gọn, rõ ràng bằng tiếng Việt, định dạng tiền tệ VNĐ dễ đọc, đưa ra gợi ý hành động cụ thể cho Quản lý.
                DỮ LIỆU HỆ THỐNG:
                """ + context;

        if (cloudAi.hasChat()) {
            try {
                var reply = cloudAi.generateChat(sys, history, question.trim());
                return new ChatAnswer(reply.text(), reply.provider());
            } catch (ApiException e) {
                var ollamaFallback = ollama.generateChat(sys, question.trim());
                if (ollamaFallback.isPresent()) {
                    return new ChatAnswer(ollamaFallback.get(), "OLLAMA");
                }
                return new ChatAnswer(localAnswer(question, s, fc, transfers)
                        + "\n\n[Đã tự động chuyển sang bộ phân tích nội bộ do kênh Cloud AI bận: " + e.getMessage() + "]",
                        "LOCAL");
            }
        }

        var ollamaReply = ollama.generateChat(sys, question.trim());
        if (ollamaReply.isPresent()) {
            return new ChatAnswer(ollamaReply.get(), "OLLAMA");
        }
        return new ChatAnswer(localAnswer(question, s, fc, transfers), "LOCAL");
    }

    private static String vnd(Number n) {
        return NumberFormat.getInstance(Locale.forLanguageTag("vi-VN")).format(n) + " đ";
    }

    private static String buildDataSnapshot(ReportService.Summary s, List<ReportService.ForecastRow> fc,
                                            List<ReportService.TransferSuggestion> transfers,
                                            List<Inventory> allInv, List<SkuView> activeSkus,
                                            List<StockService.ImportView> recentImports,
                                            List<StockService.TransferView> recentTransfers) {
        var sb = new StringBuilder();
        sb.append("- Hôm nay: ").append(vnd(s.todayRevenue())).append(" (").append(s.todayInvoices()).append(" hoá đơn)\n");
        sb.append("- 7 ngày qua: ").append(vnd(s.weekRevenue())).append(" (").append(s.weekInvoices()).append(" hoá đơn)\n");
        sb.append("- Tháng này: ").append(vnd(s.monthRevenue())).append(" (").append(s.monthInvoices()).append(" hoá đơn)\n");
        sb.append("- Doanh thu từng ngày (14 ngày): ");
        s.daily().forEach(d -> sb.append(d.date()).append("=").append(vnd(d.revenue())).append("(").append(d.invoices()).append(" HĐ); "));
        sb.append("\n- Top bán chạy (14 ngày): ");
        s.topProducts().forEach(p -> sb.append(p.name()).append(" [").append(p.code()).append("]: ")
                .append(p.quantity()).append(" SP, ").append(vnd(p.revenue())).append("; "));
        sb.append("\n- Sắp hết hàng (").append(s.lowStockCount()).append(" mặt hàng): ");
        s.lowStock().forEach(i -> sb.append("[").append(i.warehouseCode()).append("] ").append(i.productName()).append(" ").append(i.variant())
                .append(" còn ").append(i.quantity()).append(" ").append(i.unit()).append(" (ngưỡng ").append(i.minQuantity()).append("); "));
        sb.append("\n- Dự báo 7 ngày tới & gợi ý nhập (gộp toàn chuỗi): ");
        fc.stream().limit(12).forEach(r -> sb.append(r.name()).append(" [").append(r.code()).append("]: tồn ").append(r.currentStock())
                .append(", bán 4 tuần ").append(r.weeklySales()).append(", dự báo 7 ngày=").append(r.forecastNext7Days())
                .append(", nên nhập=").append(r.suggestedImport()).append(" ").append(r.unit()).append("; "));
        if (!transfers.isEmpty()) {
            sb.append("\n- Gợi ý điều chuyển nội bộ giữa các kho: ");
            transfers.stream().limit(8).forEach(t -> sb.append("Chuyển ").append(t.suggestedQuantity()).append(" ")
                    .append(t.unit()).append(" ").append(t.skuName()).append(" từ ").append(t.fromWarehouseCode())
                    .append(" sang ").append(t.toWarehouseCode()).append("; "));
        }
        // Đính kèm toàn bộ danh mục SKU & tồn kho hiện tại theo từng kho để AI trả lời chính xác cả hàng mới tạo/mới nhập
        var invBySkuId = new LinkedHashMap<Long, List<Inventory>>();
        for (var row : allInv) {
            invBySkuId.computeIfAbsent(row.sku.id, k -> new ArrayList<>()).add(row);
        }
        sb.append("\n- Tồn kho hiện tại tất cả mặt hàng (").append(activeSkus.size()).append(" SKU):\n");
        activeSkus.stream().limit(150).forEach(sku -> {
            var rows = invBySkuId.getOrDefault(sku.id(), List.of());
            int totalQty = rows.stream().mapToInt(r -> r.quantity).sum();
            String whDetail = rows.isEmpty()
                    ? "chưa có bản ghi kho"
                    : rows.stream()
                            .map(r -> r.warehouse.code + "=" + r.quantity)
                            .collect(Collectors.joining(", "));
            sb.append("  * ").append(sku.displayName()).append(" [").append(sku.code()).append("]")
                    .append(" | Giá: ").append(vnd(sku.unitPrice()))
                    .append(" | Tổng tồn: ").append(totalQty).append(" ").append(sku.unit())
                    .append(" (").append(whDetail).append(")\n");
        });
        if (!recentImports.isEmpty()) {
            sb.append("- Lịch sử phiếu nhập kho gần đây (mới nhất trước):\n");
            recentImports.stream().limit(12).forEach(imp -> {
                String items = imp.lines().stream()
                        .map(l -> l.name() + " [" + l.code() + "] x" + l.quantity() + " (giá nhập " + vnd(l.unitCost()) + ")")
                        .collect(Collectors.joining("; "));
                sb.append("  * Phiếu nhập #").append(imp.id())
                        .append(" lúc ").append(VN_TIME.format(imp.createdAt()))
                        .append(" | Kho: ").append(imp.warehouseName())
                        .append(imp.supplierName() != null ? " | NCC: " + imp.supplierName() : "")
                        .append(" | Tổng: ").append(vnd(imp.total()))
                        .append(" | Hàng: ").append(items).append("\n");
            });
        }
        if (!recentTransfers.isEmpty()) {
            sb.append("- Lịch sử điều chuyển kho gần đây (mới nhất trước):\n");
            recentTransfers.stream().limit(8).forEach(tr -> {
                String items = tr.lines().stream()
                        .map(l -> l.name() + " [" + l.code() + "] x" + l.quantity())
                        .collect(Collectors.joining("; "));
                sb.append("  * Phiếu ").append(tr.code())
                        .append(" lúc ").append(VN_TIME.format(tr.createdAt()))
                        .append(" | ").append(tr.fromWarehouseCode()).append(" -> ").append(tr.toWarehouseCode())
                        .append(" | Hàng: ").append(items).append("\n");
            });
        }
        return sb.toString();
    }

    private static String localAnswer(String q, ReportService.Summary s, List<ReportService.ForecastRow> fc,
                                      List<ReportService.TransferSuggestion> transfers) {
        String lower = q.toLowerCase(Locale.ROOT);
        var sb = new StringBuilder();
        if (lower.contains("điều chuyển") || lower.contains("chuyển kho") || lower.contains("chi nhánh")) {
            if (transfers.isEmpty()) {
                sb.append("Hiện chưa có cửa hàng bán lẻ nào thiếu hàng cần kéo từ Kho Tổng hoặc chi nhánh khác.\n");
            } else {
                sb.append("Gợi ý điều chuyển hàng nội bộ ngay hôm nay:\n");
                transfers.stream().limit(6).forEach(t -> sb.append("- Chuyển ").append(t.suggestedQuantity()).append(" ")
                        .append(t.unit()).append(" ").append(t.skuName()).append(" (").append(t.skuCode()).append(") từ ")
                        .append(t.fromWarehouseCode()).append(" sang ").append(t.toWarehouseCode())
                        .append(" (").append(t.reason()).append(")\n"));
            }
        }
        if (lower.contains("nhập") || lower.contains("dự báo") || lower.contains("hết") || lower.contains("tồn")) {
            var need = fc.stream().filter(r -> r.suggestedImport() > 0).limit(8).toList();
            if (need.isEmpty()) sb.append("Hiện tại tồn kho của tất cả mặt hàng đều đủ cho nhu cầu dự kiến 7 ngày tới.\n");
            else {
                sb.append("Các mặt hàng nên ưu tiên nhập thêm cho 7 ngày tới:\n");
                for (var r : need)
                    sb.append("- ").append(r.name()).append(" (").append(r.code()).append("): tồn ").append(r.currentStock())
                            .append(" ").append(r.unit()).append(", dự báo bán ").append(r.forecastNext7Days())
                            .append(" -> gợi ý nhập ").append(r.suggestedImport()).append(" ").append(r.unit()).append("\n");
            }
        }
        if (lower.contains("bán chạy") || lower.contains("top") || lower.contains("doanh thu") || sb.isEmpty()) {
            sb.append("Tổng quan doanh thu:\n")
                    .append("- Hôm nay: ").append(vnd(s.todayRevenue())).append(" (").append(s.todayInvoices()).append(" hoá đơn)\n")
                    .append("- 7 ngày qua: ").append(vnd(s.weekRevenue())).append(" (").append(s.weekInvoices()).append(" hoá đơn)\n")
                    .append("- Tháng này: ").append(vnd(s.monthRevenue())).append(" (").append(s.monthInvoices()).append(" hoá đơn)\n");
            if (!s.topProducts().isEmpty()) {
                sb.append("Mặt hàng bán chạy nhất 14 ngày qua:\n");
                s.topProducts().stream().limit(5).forEach(p -> sb.append("- ").append(p.name())
                        .append(": ").append(p.quantity()).append(" SP (").append(vnd(p.revenue())).append(")\n"));
            }
        }
        sb.append("\n(Đang dùng bộ phân tích nội bộ. Điền GROQ_API_KEY hoặc MISTRAL_API_KEY trong code/.env để bật trả lời tự nhiên tốc độ cao.)");
        return sb.toString();
    }
}
