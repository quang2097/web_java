package com.supermarket.modules.stock;

import com.supermarket.common.ApiException;
import com.supermarket.domain.*;
import com.supermarket.modules.audit.AuditService;
import com.supermarket.modules.catalog.CatalogViews.WarehouseView;
import com.supermarket.repository.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Tồn kho đa điểm, chính sách kho, phiếu nhập hàng và phiếu điều chuyển kho chống deadlock. */
@Service
public class StockService {
    private final WarehouseRepository warehouses;
    private final InventoryRepository inventory;
    private final SkuRepository skus;
    private final SupplierRepository suppliers;
    private final ImportReceiptRepository receipts;
    private final ImportLineRepository importLines;
    private final StockTransferRepository transfers;
    private final StockTransferLineRepository transferLines;
    private final AccountRepository accounts;
    private final AuditService audit;

    public StockService(WarehouseRepository warehouses, InventoryRepository inventory, SkuRepository skus,
                        SupplierRepository suppliers, ImportReceiptRepository receipts, ImportLineRepository importLines,
                        StockTransferRepository transfers, StockTransferLineRepository transferLines,
                        AccountRepository accounts, AuditService audit) {
        this.warehouses = warehouses; this.inventory = inventory; this.skus = skus; this.suppliers = suppliers;
        this.receipts = receipts; this.importLines = importLines; this.transfers = transfers;
        this.transferLines = transferLines; this.accounts = accounts; this.audit = audit;
    }

    /** Ưu tiên kho bán lẻ (RETAIL) đầu tiên để làm cửa hàng mặc định khi thu ngân chưa mở ca. */
    @Transactional
    public Warehouse storeWarehouse() {
        return warehouses.findFirstByTypeOrderByIdAsc(Warehouse.Type.RETAIL)
                .or(warehouses::findFirstByOrderByIdAsc)
                .orElseGet(() -> {
                    var w = new Warehouse();
                    w.code = "MAIN"; w.name = "Kho cửa hàng"; w.type = Warehouse.Type.RETAIL; w.idleLockMinutes = 30;
                    return warehouses.save(w);
                });
    }

    @Transactional
    public Inventory ensureInventoryRow(Sku sku) {
        return ensureInventoryRow(storeWarehouse(), sku);
    }

    @Transactional
    public Inventory ensureInventoryRow(Warehouse w, Sku sku) {
        return inventory.findByWarehouseIdAndSkuId(w.id, sku.id).orElseGet(() -> {
            var i = new Inventory();
            i.warehouse = w; i.sku = sku; i.quantity = 0;
            return inventory.saveAndFlush(i);
        });
    }

    public record InventoryView(Long id, Long warehouseId, String warehouseCode, String warehouseName,
                                Long skuId, String code, String productName, String variant, String unit,
                                String categoryName, int quantity, int minQuantity, boolean low) {
        static InventoryView of(Inventory i) {
            var s = i.sku; var p = s.product;
            return new InventoryView(i.id, i.warehouse.id, i.warehouse.code, i.warehouse.name,
                    s.id, s.code, p.name, s.variant, s.unit,
                    p.category == null ? null : p.category.name, i.quantity, i.minQuantity, i.quantity <= i.minQuantity);
        }
    }
    public record ImportLineInput(Long skuId, int quantity, BigDecimal unitCost) {}
    public record ImportInput(Long supplierId, Long warehouseId, String note, List<ImportLineInput> lines) {}
    public record ImportLineView(Long skuId, String code, String name, int quantity, BigDecimal unitCost) {}
    public record ImportView(Long id, String supplierName, String warehouseName, String employeeName, Instant createdAt,
                             String note, BigDecimal total, List<ImportLineView> lines) {}

    public record TransferLineInput(Long skuId, int quantity) {}
    public record TransferInput(Long fromWarehouseId, Long toWarehouseId, String note, List<TransferLineInput> lines) {}
    public record TransferLineView(Long skuId, String code, String name, int quantity) {}
    public record TransferView(Long id, String code, Long fromWarehouseId, String fromWarehouseCode, String fromWarehouseName,
                               Long toWarehouseId, String toWarehouseCode, String toWarehouseName,
                               String employeeName, String note, Instant createdAt, List<TransferLineView> lines) {}

    @Transactional(readOnly = true)
    public List<InventoryView> listInventory() { return listInventory(null); }

    @Transactional(readOnly = true)
    public List<InventoryView> listInventory(Long warehouseId) {
        return inventory.findAllDetailed().stream()
                .filter(i -> warehouseId == null || i.warehouse.id.equals(warehouseId))
                .map(InventoryView::of).toList();
    }

    @Transactional(readOnly = true)
    public List<InventoryView> lowStock() { return lowStock(null); }

    @Transactional(readOnly = true)
    public List<InventoryView> lowStock(Long warehouseId) {
        return listInventory(warehouseId).stream().filter(InventoryView::low)
                .sorted(Comparator.comparingInt(InventoryView::quantity)).toList();
    }

    @Transactional
    public void setMinQuantity(long inventoryId, int min) {
        if (min < 0) throw ApiException.badRequest("Ngưỡng cảnh báo không hợp lệ.");
        inventory.findById(inventoryId).orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng tồn kho.")).minQuantity = min;
    }

    @Transactional(readOnly = true)
    public List<WarehouseView> listWarehouses() {
        return warehouses.findAllByOrderByIdAsc().stream().map(WarehouseView::of).toList();
    }

    @Transactional(readOnly = true)
    public List<WarehouseView> listRetailWarehouses() {
        return warehouses.findByTypeOrderByIdAsc(Warehouse.Type.RETAIL).stream().map(WarehouseView::of).toList();
    }

    @Transactional
    public WarehouseView createWarehouse(String code, String name) {
        return createWarehouse(code, name, Warehouse.Type.RETAIL, 30);
    }

    @Transactional
    public WarehouseView createWarehouse(String code, String name, Warehouse.Type type, Integer idleLockMinutes) {
        if (warehouses.existsByCode(code.trim())) throw ApiException.conflict("Mã kho đã tồn tại.");
        int idle = idleLockMinutes == null ? 30 : idleLockMinutes;
        checkIdleLockMinutes(idle);
        var w = new Warehouse();
        w.code = code.trim();
        w.name = name.trim();
        w.type = type == null ? Warehouse.Type.RETAIL : type;
        w.idleLockMinutes = idle;
        var saved = warehouses.save(w);
        audit.record("WAREHOUSE_CREATE", "WAREHOUSE", saved.code,
                "Tạo kho " + saved.code + " (" + saved.type + ", khóa màn hình " + saved.idleLockMinutes + " phút)");
        return WarehouseView.of(saved);
    }

    /** Chỉ ADMIN gọi được (/api/admin/**): cấu hình loại kho và thời gian tự khóa màn hình chờ. */
    @Transactional
    public WarehouseView updatePolicy(String actorName, long warehouseId, Warehouse.Type type, Integer idleLockMinutes) {
        if (type == null || idleLockMinutes == null)
            throw ApiException.badRequest("Cần chọn loại kho và thời gian tự khóa màn hình.");
        checkIdleLockMinutes(idleLockMinutes);
        var w = warehouses.findById(warehouseId).orElseThrow(() -> ApiException.notFound("Không tìm thấy kho."));
        w.type = type;
        w.idleLockMinutes = idleLockMinutes;
        audit.record(actorName, "WAREHOUSE_POLICY_UPDATE", "WAREHOUSE", w.code,
                "Cập nhật chính sách kho " + w.code + ": loại=" + w.type + ", tự khóa=" + w.idleLockMinutes + " phút");
        return WarehouseView.of(w);
    }

    private static void checkIdleLockMinutes(int minutes) {
        if (minutes != 0 && minutes != 30 && minutes != 60)
            throw ApiException.badRequest("Thời gian tự khóa màn hình chờ chỉ nhận 0 (tắt), 30 hoặc 60 phút.");
    }

    /** Nhập hàng: tạo phiếu nhập và cộng tồn kho trong cùng một giao dịch. */
    @Transactional
    public ImportView createImport(String accountName, ImportInput in) {
        if (in.lines() == null || in.lines().isEmpty()) throw ApiException.badRequest("Phiếu nhập cần ít nhất một mặt hàng.");
        var account = accounts.findByAccountName(accountName).orElseThrow(() -> ApiException.forbidden("Tài khoản không tồn tại."));
        var r = new ImportReceipt();
        r.employee = account.employee;
        r.warehouse = in.warehouseId() == null ? storeWarehouse()
                : warehouses.findById(in.warehouseId()).orElseThrow(() -> ApiException.badRequest("Kho không hợp lệ."));
        r.supplier = in.supplierId() == null ? null
                : suppliers.findById(in.supplierId()).orElseThrow(() -> ApiException.badRequest("Nhà cung cấp không hợp lệ."));
        r.note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        receipts.save(r);
        var total = BigDecimal.ZERO;
        for (var li : in.lines()) {
            if (li == null || li.skuId() == null) throw ApiException.badRequest("Chọn mặt hàng cho từng dòng phiếu nhập.");
            if (li.quantity() <= 0) throw ApiException.badRequest("Số lượng nhập phải lớn hơn 0.");
            if (li.unitCost() == null || li.unitCost().signum() < 0) throw ApiException.badRequest("Giá nhập không hợp lệ.");
            var sku = skus.findById(li.skuId()).orElseThrow(() -> ApiException.badRequest("Mặt hàng không hợp lệ."));
            var line = new ImportLine();
            line.receipt = r; line.sku = sku; line.quantity = li.quantity(); line.unitCost = li.unitCost();
            importLines.save(line);
            ensureInventoryRow(r.warehouse, sku).quantity += li.quantity();
            total = total.add(li.unitCost().multiply(BigDecimal.valueOf(li.quantity())));
        }
        r.total = total;
        inventory.flush();
        audit.record(accountName, "STOCK_IMPORT", "IMPORT_RECEIPT", r.id, "Nhập kho " + r.warehouse.code + ": "
                + in.lines().size() + " dòng hàng, tổng " + total.toPlainString() + " VND");
        return view(r);
    }

    private ImportView view(ImportReceipt r) {
        var lines = importLines.findByReceiptIdOrderByIdAsc(r.id).stream()
                .map(l -> new ImportLineView(l.sku.id, l.sku.code, l.sku.product.name + " " + l.sku.variant, l.quantity, l.unitCost))
                .toList();
        return new ImportView(r.id, r.supplier == null ? null : r.supplier.name, r.warehouse.name, r.employee.fullName,
                r.createdAt, r.note, r.total, lines);
    }

    @Transactional(readOnly = true)
    public List<ImportView> recentImports() {
        return receipts.findRecent(PageRequest.of(0, 50)).stream().map(this::view).toList();
    }

    /**
     * Điều chuyển kho chống Deadlock (TDD 5.3):
     * 1. Khởi tạo sẵn dòng inventory ở cả kho xuất và kho nhập.
     * 2. Sắp xếp mọi cặp (warehouseId, skuId) theo thứ tự tăng dần trước khi đọc và cập nhật số lượng (@Version).
     */
    @Transactional
    public TransferView createTransfer(String accountName, TransferInput in) {
        if (in.fromWarehouseId() == null || in.toWarehouseId() == null)
            throw ApiException.badRequest("Chọn kho xuất và kho nhập.");
        if (in.fromWarehouseId().equals(in.toWarehouseId()))
            throw ApiException.badRequest("Kho xuất và kho nhập phải khác nhau.");
        if (in.lines() == null || in.lines().isEmpty())
            throw ApiException.badRequest("Phiếu điều chuyển cần ít nhất một mặt hàng.");

        var account = accounts.findByAccountName(accountName).orElseThrow(() -> ApiException.forbidden("Tài khoản không tồn tại."));
        var fromWh = warehouses.findById(in.fromWarehouseId()).orElseThrow(() -> ApiException.badRequest("Kho xuất không hợp lệ."));
        var toWh = warehouses.findById(in.toWarehouseId()).orElseThrow(() -> ApiException.badRequest("Kho nhập không hợp lệ."));

        var merged = new TreeMap<Long, Integer>();
        for (var l : in.lines()) {
            if (l.skuId() == null || l.quantity() <= 0 || l.quantity() > 99_999)
                throw ApiException.badRequest("Số lượng điều chuyển không hợp lệ.");
            merged.merge(l.skuId(), l.quantity(), Integer::sum);
        }

        var skuMap = new HashMap<Long, Sku>();
        for (Long skuId : merged.keySet()) {
            var sku = skus.findById(skuId).orElseThrow(() -> ApiException.badRequest("Mặt hàng không hợp lệ."));
            skuMap.put(skuId, sku);
            ensureInventoryRow(fromWh, sku);
            ensureInventoryRow(toWh, sku);
        }

        record LockKey(long warehouseId, long skuId) {}
        var keys = new ArrayList<LockKey>(merged.size() * 2);
        for (Long skuId : merged.keySet()) {
            keys.add(new LockKey(fromWh.id, skuId));
            keys.add(new LockKey(toWh.id, skuId));
        }
        keys.sort(Comparator.comparingLong(LockKey::warehouseId).thenComparingLong(LockKey::skuId));

        for (var key : keys) {
            var row = inventory.findByWarehouseIdAndSkuId(key.warehouseId(), key.skuId())
                    .orElseThrow(() -> ApiException.conflict("Không tìm thấy dòng tồn kho."));
            int qty = merged.get(key.skuId());
            if (key.warehouseId() == fromWh.id) {
                var sku = skuMap.get(key.skuId());
                if (row.quantity < qty) {
                    throw ApiException.conflict("Kho " + fromWh.code + " không đủ hàng cho "
                            + (sku.product.name + " " + sku.variant).trim() + " (còn " + row.quantity + ").");
                }
                row.quantity -= qty;
            } else {
                row.quantity += qty;
            }
        }
        inventory.flush();

        var t = new StockTransfer();
        t.code = "CK-TMP-" + UUID.randomUUID().toString().substring(0, 8);
        t.fromWarehouse = fromWh;
        t.toWarehouse = toWh;
        t.employee = account.employee;
        t.note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        transfers.saveAndFlush(t);
        t.code = "CK" + String.format("%06d", t.id);

        for (var entry : merged.entrySet()) {
            var line = new StockTransferLine();
            line.transfer = t;
            line.sku = skuMap.get(entry.getKey());
            line.quantity = entry.getValue();
            transferLines.save(line);
        }
        transfers.flush();
        audit.record(accountName, "STOCK_TRANSFER", "STOCK_TRANSFER", t.code,
                "Điều chuyển " + merged.size() + " mã hàng từ " + fromWh.code + " sang " + toWh.code);
        return transferView(t);
    }

    @Transactional(readOnly = true)
    public List<TransferView> recentTransfers() {
        return transfers.findRecent(PageRequest.of(0, 50)).stream().map(this::transferView).toList();
    }

    private TransferView transferView(StockTransfer t) {
        var lineViews = transferLines.findByTransferIdOrderByIdAsc(t.id).stream()
                .map(l -> new TransferLineView(l.sku.id, l.sku.code,
                        (l.sku.product.name + " " + l.sku.variant).trim(), l.quantity))
                .toList();
        return new TransferView(t.id, t.code, t.fromWarehouse.id, t.fromWarehouse.code, t.fromWarehouse.name,
                t.toWarehouse.id, t.toWarehouse.code, t.toWarehouse.name,
                t.employee.fullName, t.note, t.createdAt, lineViews);
    }
}