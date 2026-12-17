package com.supermarket.modules.report;

import com.supermarket.domain.*;
import com.supermarket.modules.stock.StockService;
import com.supermarket.repository.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Báo cáo doanh thu (lọc theo toàn chuỗi hoặc từng chi nhánh), xuất tệp CSV UTF-8 BOM mở thẳng bằng Excel,
 * dự báo nhu cầu 7 ngày tới, gợi ý điều chuyển kho nội bộ và gợi ý mua kèm tại quầy POS.
 */
@Service
public class ReportService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final InvoiceRepository invoices;
    private final InvoiceLineRepository lines;
    private final SkuRepository skus;
    private final WarehouseRepository warehouses;
    private final StockService stock;

    public ReportService(InvoiceRepository invoices, InvoiceLineRepository lines,
                         SkuRepository skus, WarehouseRepository warehouses, StockService stock) {
        this.invoices = invoices;
        this.lines = lines;
        this.skus = skus;
        this.warehouses = warehouses;
        this.stock = stock;
    }

    public record DailyRevenue(LocalDate date, BigDecimal revenue, long invoices) {}
    public record TopProduct(Long skuId, String code, String name, long quantity, BigDecimal revenue) {}
    public record Summary(BigDecimal todayRevenue, long todayInvoices, BigDecimal weekRevenue, long weekInvoices,
                          BigDecimal monthRevenue, long monthInvoices, long totalSkus, long lowStockCount,
                          List<DailyRevenue> daily, List<TopProduct> topProducts, List<StockService.InventoryView> lowStock) {}
    public record ForecastRow(Long skuId, String code, String name, String unit, int currentStock, int minQuantity,
                              List<Integer> weeklySales, double forecastNext7Days, int suggestedImport) {}
    public record TransferSuggestion(Long fromWarehouseId, String fromWarehouseCode, String fromWarehouseName,
                                     Long toWarehouseId, String toWarehouseCode, String toWarehouseName,
                                     Long skuId, String skuCode, String skuName, String unit,
                                     int fromAvailable, int toCurrent, int toMinQuantity,
                                     int suggestedQuantity, String reason) {}

    private static Instant startOf(LocalDate d) { return d.atStartOfDay(ZONE).toInstant(); }

    @Transactional(readOnly = true)
    public Summary summary(int days) { return summary(days, null); }

    @Transactional(readOnly = true)
    public Summary summary(int days, Long warehouseId) {
        days = Math.min(Math.max(days, 7), 90);
        var today = LocalDate.now(ZONE);
        var tomorrow = startOf(today.plusDays(1));
        var todayList = filterWarehouse(invoices.findPaidBetween(startOf(today), tomorrow), warehouseId);
        var weekList = filterWarehouse(invoices.findPaidBetween(startOf(today.minusDays(6)), tomorrow), warehouseId);
        var monthList = filterWarehouse(invoices.findPaidBetween(startOf(today.withDayOfMonth(1)), tomorrow), warehouseId);
        var rangeList = filterWarehouse(invoices.findPaidBetween(startOf(today.minusDays(days - 1)), tomorrow), warehouseId);

        var byDay = rangeList.stream().collect(Collectors.groupingBy(i -> i.paidAt.atZone(ZONE).toLocalDate()));
        var daily = new ArrayList<DailyRevenue>();
        for (int k = days - 1; k >= 0; k--) {
            var d = today.minusDays(k);
            var list = byDay.getOrDefault(d, List.of());
            daily.add(new DailyRevenue(d, sum(list), list.size()));
        }
        var low = stock.lowStock(warehouseId);
        return new Summary(sum(todayList), todayList.size(), sum(weekList), weekList.size(),
                sum(monthList), monthList.size(), skus.count(), low.size(),
                daily, topProducts(days, 10, warehouseId), low);
    }

    private static List<Invoice> filterWarehouse(List<Invoice> list, Long warehouseId) {
        if (warehouseId == null) return list;
        return list.stream().filter(i -> i.warehouse != null && warehouseId.equals(i.warehouse.id)).toList();
    }

    private static BigDecimal sum(List<Invoice> list) {
        return list.stream().map(i -> i.total).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Transactional(readOnly = true)
    public List<TopProduct> topProducts(int days, int limit) { return topProducts(days, limit, null); }

    @Transactional(readOnly = true)
    public List<TopProduct> topProducts(int days, int limit, Long warehouseId) {
        var today = LocalDate.now(ZONE);
        var paidLines = lines.findPaidBetween(startOf(today.minusDays(Math.max(days, 1) - 1)), startOf(today.plusDays(1)));
        record Acc(Sku s, long qty, BigDecimal rev) {}
        var map = new HashMap<Long, Acc>();
        for (var l : paidLines) {
            if (warehouseId != null && (l.invoice.warehouse == null || !warehouseId.equals(l.invoice.warehouse.id))) {
                continue;
            }
            var lineRev = l.unitPrice.multiply(BigDecimal.valueOf(l.quantity));
            map.compute(l.sku.id, (k, v) -> v == null ? new Acc(l.sku, l.quantity, lineRev)
                    : new Acc(v.s, v.qty + l.quantity, v.rev.add(lineRev)));
        }
        return map.values().stream()
                .sorted(Comparator.comparingLong(Acc::qty).reversed().thenComparing(a -> a.rev, Comparator.reverseOrder()))
                .limit(Math.min(Math.max(limit, 1), 30))
                .map(a -> new TopProduct(a.s.id, a.s.code, (a.s.product.name + " " + a.s.variant).trim(), a.qty, a.rev))
                .toList();
    }

    /** Dự báo nhu cầu 7 ngày tới theo trung bình động có trọng số 4 tuần gần nhất (gộp chuẩn theo SKU và phạm vi kho). */
    @Transactional(readOnly = true)
    public List<ForecastRow> forecast() { return forecast(null); }

    @Transactional(readOnly = true)
    public List<ForecastRow> forecast(Long warehouseId) {
        var now = Instant.now();
        var w = new Instant[]{now, now.minus(Duration.ofDays(7)), now.minus(Duration.ofDays(14)),
                now.minus(Duration.ofDays(21)), now.minus(Duration.ofDays(28))};
        var paidLines = lines.findPaidBetween(w[4], w[0]);
        var sales = new HashMap<Long, int[]>();
        for (var l : paidLines) {
            if (warehouseId != null && (l.invoice.warehouse == null || !warehouseId.equals(l.invoice.warehouse.id))) {
                continue;
            }
            var t = l.invoice.paidAt;
            int idx = !t.isBefore(w[1]) ? 0 : !t.isBefore(w[2]) ? 1 : !t.isBefore(w[3]) ? 2 : 3;
            sales.computeIfAbsent(l.sku.id, k -> new int[4])[idx] += l.quantity;
        }

        // Gộp tồn kho và ngưỡng tối thiểu theo từng mã SKU trong phạm vi đang xem (tránh nhân bản dòng khi chuỗi có nhiều kho)
        record AggStock(Long skuId, String code, String name, String unit, int quantity, int minQuantity) {}
        var grouped = new LinkedHashMap<Long, AggStock>();
        for (var inv : stock.listInventory(warehouseId)) {
            String fullName = (inv.productName() + " " + inv.variant()).trim();
            grouped.compute(inv.skuId(), (k, prev) -> prev == null
                    ? new AggStock(inv.skuId(), inv.code(), fullName, inv.unit(), inv.quantity(), inv.minQuantity())
                    : new AggStock(prev.skuId, prev.code, prev.name, prev.unit,
                            prev.quantity + inv.quantity(), prev.minQuantity + inv.minQuantity()));
        }

        var weights = new double[]{0.4, 0.3, 0.2, 0.1};
        return grouped.values().stream().map(agg -> {
            var s = sales.getOrDefault(agg.skuId(), new int[4]);
            double fc = 0;
            for (int i = 0; i < 4; i++) fc += weights[i] * s[i];
            fc = BigDecimal.valueOf(fc).setScale(1, RoundingMode.HALF_UP).doubleValue();
            int target = (int) Math.ceil(fc * 1.2) + agg.minQuantity();
            int suggest = Math.max(0, target - agg.quantity());
            return new ForecastRow(agg.skuId(), agg.code(), agg.name(), agg.unit(),
                    agg.quantity(), agg.minQuantity(), List.of(s[0], s[1], s[2], s[3]), fc, suggest);
        }).sorted(Comparator.comparingInt(ForecastRow::suggestedImport).reversed()
                .thenComparing(Comparator.comparingDouble(ForecastRow::forecastNext7Days).reversed())).toList();
    }

    /**
     * Gợi ý điều chuyển hàng nội bộ: ưu tiên kéo hàng dư từ Kho Tổng (CENTRAL) hoặc chi nhánh còn dư
     * sang các cửa hàng bán lẻ (RETAIL) đang chạm ngưỡng tồn thấp.
     */
    @Transactional(readOnly = true)
    public List<TransferSuggestion> transferSuggestions() {
        var whMap = warehouses.findAllByOrderByIdAsc().stream()
                .collect(Collectors.toMap(w -> w.id, w -> w));
        if (whMap.size() < 2) return List.of();

        var allInv = stock.listInventory();
        var bySku = allInv.stream().collect(Collectors.groupingBy(StockService.InventoryView::skuId));
        var suggestions = new ArrayList<TransferSuggestion>();

        for (var entry : bySku.entrySet()) {
            var rows = entry.getValue();
            var lowRetail = rows.stream()
                    .filter(r -> {
                        var wh = whMap.get(r.warehouseId());
                        return wh != null && wh.type == Warehouse.Type.RETAIL && r.low();
                    })
                    .sorted(Comparator.comparingInt(StockService.InventoryView::quantity))
                    .toList();
            if (lowRetail.isEmpty()) continue;

            for (var needy : lowRetail) {
                var donor = rows.stream()
                        .filter(r -> !r.warehouseId().equals(needy.warehouseId()) && r.quantity() > r.minQuantity() + 2)
                        .max(Comparator
                                .comparingInt((StockService.InventoryView r) -> {
                                    var wh = whMap.get(r.warehouseId());
                                    return wh != null && wh.type == Warehouse.Type.CENTRAL ? 1 : 0;
                                })
                                .thenComparingInt(r -> r.quantity() - r.minQuantity()))
                        .orElse(null);
                if (donor == null) continue;

                int donorSurplus = donor.quantity() - donor.minQuantity();
                int targetQty = Math.max(needy.minQuantity() * 2, needy.minQuantity() + 6);
                int needed = Math.max(1, targetQty - needy.quantity());
                int moveQty = Math.min(donorSurplus, needed);
                if (moveQty <= 0) continue;

                String skuName = (needy.productName() + " " + needy.variant()).trim();
                String reason = needy.warehouseCode() + " chỉ còn " + needy.quantity() + " " + needy.unit()
                        + " (ngưỡng " + needy.minQuantity() + "), trong khi " + donor.warehouseCode()
                        + " đang sẵn " + donor.quantity() + " " + needy.unit() + ".";
                suggestions.add(new TransferSuggestion(
                        donor.warehouseId(), donor.warehouseCode(), donor.warehouseName(),
                        needy.warehouseId(), needy.warehouseCode(), needy.warehouseName(),
                        needy.skuId(), needy.code(), skuName, needy.unit(),
                        donor.quantity(), needy.quantity(), needy.minQuantity(), moveQty, reason));
            }
        }
        suggestions.sort(Comparator.comparingInt(TransferSuggestion::toCurrent)
                .thenComparing(Comparator.comparingInt(TransferSuggestion::suggestedQuantity).reversed()));
        return suggestions;
    }

    /** Xuất báo cáo doanh thu, mặt hàng bán chạy và cảnh báo tồn kho dạng CSV kèm UTF-8 BOM (\uFEFF) cho Excel. */
    @Transactional(readOnly = true)
    public byte[] exportCsv(int days, Long warehouseId) {
        var s = summary(days, warehouseId);
        String scope = warehouseId == null ? "Toàn chuỗi Market Chain"
                : warehouses.findById(warehouseId).map(w -> w.code + " - " + w.name).orElse("Kho #" + warehouseId);
        var sb = new StringBuilder("\uFEFF");
        row(sb, "BÁO CÁO KINH DOANH MARKET CHAIN", scope);
        row(sb, "Khoảng thời gian (ngày)", String.valueOf(Math.min(Math.max(days, 7), 90)));
        row(sb, "Doanh thu hôm nay (VND)", s.todayRevenue().toPlainString(), "Số hóa đơn hôm nay", String.valueOf(s.todayInvoices()));
        row(sb, "Doanh thu 7 ngày (VND)", s.weekRevenue().toPlainString(), "Số hóa đơn 7 ngày", String.valueOf(s.weekInvoices()));
        row(sb, "Doanh thu tháng này (VND)", s.monthRevenue().toPlainString(), "Số hóa đơn tháng này", String.valueOf(s.monthInvoices()));
        sb.append("\r\n");

        row(sb, "DOANH THU THEO NGÀY");
        row(sb, "Ngày", "Số hóa đơn", "Doanh thu (VND)");
        for (var d : s.daily()) {
            row(sb, d.date().toString(), String.valueOf(d.invoices()), d.revenue().toPlainString());
        }
        sb.append("\r\n");

        row(sb, "TOP MẶT HÀNG BÁN CHẠY");
        row(sb, "Mã SKU", "Tên sản phẩm", "Số lượng bán", "Doanh thu dòng hàng (VND)");
        for (var p : s.topProducts()) {
            row(sb, p.code(), p.name(), String.valueOf(p.quantity()), p.revenue().toPlainString());
        }
        sb.append("\r\n");

        row(sb, "MẶT HÀNG CẢNH BÁO TỒN THẤP");
        row(sb, "Mã kho", "Mã SKU", "Tên sản phẩm", "Tồn hiện tại", "Ngưỡng tối thiểu", "Đơn vị");
        for (var low : s.lowStock()) {
            row(sb, low.warehouseCode(), low.code(), (low.productName() + " " + low.variant()).trim(),
                    String.valueOf(low.quantity()), String.valueOf(low.minQuantity()), low.unit());
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void row(StringBuilder sb, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(csvCell(cells[i]));
        }
        sb.append("\r\n");
    }

    private static String csvCell(String val) {
        if (val == null) return "";
        String safe = val;
        if (!safe.isEmpty() && "=+-@".indexOf(safe.charAt(0)) >= 0) {
            safe = "'" + safe; // Chống CSV formula injection khi mở trong Excel
        }
        boolean mustQuote = safe.indexOf(',') >= 0 || safe.indexOf('"') >= 0
                || safe.indexOf('\n') >= 0 || safe.indexOf('\r') >= 0;
        if (!mustQuote) return safe;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    /** Gợi ý mua kèm tại quầy thu ngân. */
    @Transactional(readOnly = true)
    public List<TopProduct> boughtTogether(List<Long> cartSkuIds) {
        if (cartSkuIds == null || cartSkuIds.isEmpty()) return List.of();
        var cartSet = new HashSet<>(cartSkuIds);
        var paidLines = lines.findPaidBetween(Instant.now().minus(Duration.ofDays(60)), Instant.now());
        var byInvoice = paidLines.stream().collect(Collectors.groupingBy(l -> l.invoice.id));
        var count = new HashMap<Long, Long>();
        var skuMap = new HashMap<Long, Sku>();
        for (var group : byInvoice.values()) {
            if (group.stream().anyMatch(l -> cartSet.contains(l.sku.id))) {
                for (var l : group) if (!cartSet.contains(l.sku.id) && l.sku.product.active) {
                    count.merge(l.sku.id, 1L, Long::sum);
                    skuMap.put(l.sku.id, l.sku);
                }
            }
        }
        return count.entrySet().stream()
                .sorted(Map.Entry.<Long, Long>comparingByValue().reversed())
                .limit(4)
                .map(e -> {
                    var s = skuMap.get(e.getKey());
                    return new TopProduct(s.id, s.code, (s.product.name + " " + s.variant).trim(), e.getValue(), s.unitPrice);
                })
                .toList();
    }
}