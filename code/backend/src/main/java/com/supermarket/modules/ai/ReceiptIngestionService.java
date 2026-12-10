package com.supermarket.modules.ai;

import com.supermarket.common.ApiException;
import com.supermarket.domain.*;
import com.supermarket.modules.audit.AuditService;
import com.supermarket.modules.stock.StockService;
import com.supermarket.repository.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Xử lý phiếu giao hàng tự động (Quyết định 4A):
 * Khử trùng bằng SHA-256 -> Chuỗi AI 3 lớp -> Khớp mờ SKU & NCC -> Cảnh báo tăng giá nhập -> Đẩy SSE
 * -> Quản lý kiểm tra và bấm Duyệt mới cộng tồn kho thật qua StockService.createImport().
 */
@Service
public class ReceiptIngestionService {
    private static final long MAX_BYTES = 5L * 1024L * 1024L;
    private static final Set<String> ALLOWED_EXT = Set.of(".jpg", ".jpeg", ".png", ".webp");

    private final ReceiptIngestionRepository ingestions;
    private final ReceiptIngestionLineRepository ingestionLines;
    private final SkuRepository skus;
    private final SupplierRepository suppliers;
    private final WarehouseRepository warehouses;
    private final ImportReceiptRepository importReceipts;
    private final ImportLineRepository importLines;
    private final AccountRepository accounts;
    private final StockService stock;
    private final ReceiptVisionExtractor extractor;
    private final SseHub sseHub;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Path incomingDir;
    private final Path processedDir;
    private final Path failedDir;
    private final Set<String> inFlightHashes = ConcurrentHashMap.newKeySet();

    public ReceiptIngestionService(ReceiptIngestionRepository ingestions,
                                   ReceiptIngestionLineRepository ingestionLines,
                                   SkuRepository skus, SupplierRepository suppliers,
                                   WarehouseRepository warehouses,
                                   ImportReceiptRepository importReceipts,
                                   ImportLineRepository importLines,
                                   AccountRepository accounts,
                                   StockService stock,
                                   ReceiptVisionExtractor extractor,
                                   SseHub sseHub,
                                   AuditService audit,
                                   PlatformTransactionManager txManager,
                                   @Value("${app.ai.receipts-incoming-dir:../incoming-receipts}") String incomingDir,
                                   @Value("${app.ai.receipts-processed-dir:../processed-receipts}") String processedDir,
                                   @Value("${app.ai.receipts-failed-dir:../failed-receipts}") String failedDir) {
        this.ingestions = ingestions;
        this.ingestionLines = ingestionLines;
        this.skus = skus;
        this.suppliers = suppliers;
        this.warehouses = warehouses;
        this.importReceipts = importReceipts;
        this.importLines = importLines;
        this.accounts = accounts;
        this.stock = stock;
        this.extractor = extractor;
        this.sseHub = sseHub;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.incomingDir = Path.of(incomingDir).toAbsolutePath().normalize();
        this.processedDir = Path.of(processedDir).toAbsolutePath().normalize();
        this.failedDir = Path.of(failedDir).toAbsolutePath().normalize();
        initDirectories();
    }

    public Path incomingDir() { return incomingDir; }
    public Path processedDir() { return processedDir; }
    public Path failedDir() { return failedDir; }

    private void initDirectories() {
        try {
            Files.createDirectories(incomingDir);
            Files.createDirectories(processedDir);
            Files.createDirectories(failedDir);
        } catch (IOException ignored) {}
    }

    public record IngestionLineView(Long id, String rawName, Long matchedSkuId, String matchedSkuCode,
                                    String matchedSkuName, String unit, ReceiptIngestionLine.Confidence confidence,
                                    int quantity, BigDecimal unitCost, BigDecimal prevUnitCost, String lineWarning) {
        static IngestionLineView of(ReceiptIngestionLine l) {
            var s = l.matchedSku;
            return new IngestionLineView(l.id, l.rawName,
                    s == null ? null : s.id,
                    s == null ? null : s.code,
                    s == null ? null : (s.product.name + " " + s.variant).trim(),
                    s == null ? null : s.unit,
                    l.confidence, l.quantity, l.unitCost, l.prevUnitCost, l.lineWarning);
        }
    }

    public record IngestionView(Long id, String fileName, String fileSha256, String supplierNameRaw,
                                Long matchedSupplierId, String matchedSupplierName,
                                Long targetWarehouseId, String targetWarehouseCode, String targetWarehouseName,
                                String engineUsed, ReceiptIngestion.Status status, String warningSummary,
                                Long approvedReceiptId, String handledBy, Instant createdAt, Instant handledAt,
                                List<IngestionLineView> lines) {}

    public record IngestResult(boolean duplicate, IngestionView ingestion) {}
    public record ApproveLineInput(Long skuId, int quantity, BigDecimal unitCost) {}
    public record ApproveInput(Long warehouseId, Long supplierId, String note, List<ApproveLineInput> lines) {}

    @Transactional(readOnly = true)
    public List<IngestionView> list(ReceiptIngestion.Status status) {
        var rows = status == null
                ? ingestions.findAllByOrderByCreatedAtDescIdDesc()
                : ingestions.findByStatusOrderByCreatedAtDescIdDesc(status);
        return rows.stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public IngestionView get(long id) {
        return view(ingestions.findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu giao hàng tạm.")));
    }

    /** Tải ảnh phiếu giao hàng thủ công từ trình duyệt Quản lý, đi qua đúng luồng SHA-256 + AI + SSE. */
    public IngestResult upload(String actorName, MultipartFile file, Long warehouseId) {
        if (file == null || file.isEmpty())
            throw ApiException.badRequest("Vui lòng chọn tệp ảnh phiếu giao hàng.");
        String original = Optional.ofNullable(file.getOriginalFilename()).orElse("receipt.png");
        if (!hasAllowedExtension(original))
            throw ApiException.badRequest("Chỉ chấp nhận ảnh phiếu giao hàng .jpg, .jpeg, .png hoặc .webp.");
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Không đọc được tệp ảnh tải lên.");
        }
        if (bytes.length == 0 || bytes.length > MAX_BYTES)
            throw ApiException.badRequest("Dung lượng ảnh không hợp lệ (tối đa 5MB).");

        Path tempPath = null;
        try {
            initDirectories();
            tempPath = Files.createTempFile(processedDir, "upload-", "-" + sanitizeFileName(original));
            Files.write(tempPath, bytes);
            return ingestBytes(tempPath, original, bytes, warehouseId, actorName);
        } catch (IOException e) {
            throw new IllegalStateException("Không lưu được tệp ảnh phiếu giao hàng.", e);
        } finally {
            if (tempPath != null) {
                try { Files.deleteIfExists(tempPath); } catch (IOException ignored) {}
            }
        }
    }

    /** Được gọi bởi ReceiptFolderWatcher khi có tệp mới xuất hiện trong incoming-receipts/. */
    public Optional<IngestResult> ingestFromIncomingFile(Path file) {
        if (file == null || !Files.isRegularFile(file)) return Optional.empty();
        String fileName = file.getFileName().toString();
        if (fileName.startsWith(".") || fileName.endsWith(".tmp") || fileName.endsWith(".part")) {
            return Optional.empty();
        }
        if (!hasAllowedExtension(fileName)) {
            moveQuietly(file, failedDir, "unsupported_");
            sseHub.broadcast("RECEIPT_FAILED", Map.of(
                    "fileName", fileName,
                    "message", "Định dạng tệp không hỗ trợ (chỉ nhận JPG/PNG/WEBP): " + fileName));
            return Optional.empty();
        }
        try {
            long size = Files.size(file);
            if (size <= 0 || size > MAX_BYTES) {
                moveQuietly(file, failedDir, "oversize_");
                sseHub.broadcast("RECEIPT_FAILED", Map.of(
                        "fileName", fileName,
                        "message", "Ảnh rỗng hoặc vượt quá giới hạn 5MB: " + fileName));
                return Optional.empty();
            }
            byte[] bytes = Files.readAllBytes(file);
            var res = ingestBytes(file, fileName, bytes, null, AuditService.SYSTEM);
            return Optional.of(res);
        } catch (Exception e) {
            moveQuietly(file, failedDir, "failed_");
            sseHub.broadcast("RECEIPT_FAILED", Map.of(
                    "fileName", fileName,
                    "message", "Lỗi đọc phiếu giao hàng " + fileName + ": " + e.getMessage()));
            return Optional.empty();
        }
    }

    private IngestResult ingestBytes(Path sourceFile, String fileName, byte[] bytes,
                                     Long targetWarehouseId, String actorName) throws IOException {
        String sha = sha256Hex(bytes);
        if (!inFlightHashes.add(sha)) {
            var existing = tx.execute(s -> ingestions.findByFileSha256(sha).map(this::view).orElse(null));
            if (existing != null) return new IngestResult(true, existing);
        }
        try {
            var existingView = tx.execute(s -> ingestions.findByFileSha256(sha).map(this::view).orElse(null));
            if (existingView != null) {
                if (sourceFile != null && sourceFile.startsWith(incomingDir)) {
                    moveQuietly(sourceFile, processedDir, "dup_");
                }
                sseHub.broadcast("RECEIPT_DUPLICATE", Map.of(
                        "duplicate", true,
                        "id", existingView.id(),
                        "fileName", fileName,
                        "fileSha256", sha,
                        "message", "Tệp ảnh " + fileName + " trùng mã SHA-256 với phiếu #" + existingView.id()));
                return new IngestResult(true, existingView);
            }

            initDirectories();
            String storedName = System.currentTimeMillis() + "_" + sanitizeFileName(fileName);
            Path storedTarget = processedDir.resolve(storedName);
            if (sourceFile != null && sourceFile.startsWith(incomingDir) && Files.exists(sourceFile)) {
                Files.move(sourceFile, storedTarget, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.write(storedTarget, bytes);
            }

            record CatalogSnapshot(List<Sku> skus, List<Supplier> suppliers) {}
            var snapshot = tx.execute(s -> new CatalogSnapshot(skus.findAllActive(), suppliers.findAll()));
            var extracted = extractor.extract(storedTarget, fileName, bytes, snapshot.skus(), snapshot.suppliers());

            Long createdId = tx.execute(s -> persistDraft(fileName, sha, storedTarget, targetWarehouseId,
                    actorName, extracted));
            var createdView = tx.execute(s -> get(Objects.requireNonNull(createdId)));
            sseHub.broadcast("RECEIPT_PARSED", createdView);
            return new IngestResult(false, createdView);
        } finally {
            inFlightHashes.remove(sha);
        }
    }

    private Long persistDraft(String fileName, String sha, Path storedTarget,
                              Long requestedWarehouseId, String actorName,
                              ReceiptVisionExtractor.ExtractedReceipt extracted) {
        var activeSkus = skus.findAllActive();
        var allSuppliers = suppliers.findAll();
        Warehouse targetWh = requestedWarehouseId != null
                ? warehouses.findById(requestedWarehouseId).orElseGet(this::defaultReceivingWarehouse)
                : defaultReceivingWarehouse();
        Supplier matchedSupplier = matchSupplier(extracted.supplierName(), allSuppliers);

        var ing = new ReceiptIngestion();
        ing.fileName = truncate(fileName, 255);
        ing.fileSha256 = sha;
        ing.storedPath = truncate(storedTarget.toString(), 500);
        ing.supplierNameRaw = extracted.supplierName() == null ? null : truncate(extracted.supplierName(), 200);
        ing.matchedSupplier = matchedSupplier;
        ing.targetWarehouse = targetWh;
        ing.engineUsed = extracted.engineUsed();
        ing.status = ReceiptIngestion.Status.DRAFT;
        ingestions.saveAndFlush(ing);

        int priceIncreaseCount = 0;
        int reviewNeededCount = 0;

        for (var el : extracted.lines()) {
            var match = matchSku(el.codeHint(), el.rawName(), activeSkus);
            var line = new ReceiptIngestionLine();
            line.ingestion = ing;
            line.rawName = truncate(el.rawName() == null || el.rawName().isBlank() ? "Mặt hàng chưa rõ tên" : el.rawName(), 255);
            line.matchedSku = match.sku();
            line.confidence = match.confidence();
            line.quantity = Math.max(1, el.quantity());

            BigDecimal prevCost = null;
            if (match.sku() != null) {
                var latest = importLines.findLatestBySkuId(match.sku().id, PageRequest.of(0, 1));
                if (!latest.isEmpty()) prevCost = latest.get(0).unitCost;
            }
            BigDecimal unitCost = el.unitCost() != null && el.unitCost().signum() > 0
                    ? el.unitCost()
                    : (prevCost != null ? prevCost : (match.sku() != null ? match.sku().unitPrice : BigDecimal.ZERO));
            line.unitCost = unitCost;
            line.prevUnitCost = prevCost;

            var warnings = new ArrayList<String>();
            if (match.sku() == null) {
                reviewNeededCount++;
                warnings.add("Chưa khớp tự động mã SKU, cần chọn mặt hàng.");
            } else if (match.confidence() == ReceiptIngestionLine.Confidence.LOW) {
                reviewNeededCount++;
                warnings.add("Khớp mờ theo tên, cần kiểm tra lại mã SKU.");
            }
            if (prevCost != null && unitCost.compareTo(prevCost) > 0) {
                priceIncreaseCount++;
                warnings.add("Giá nhập tăng từ " + prevCost.toPlainString() + " lên " + unitCost.toPlainString() + " VND.");
            }
            line.lineWarning = warnings.isEmpty() ? null : truncate(String.join(" ", warnings), 300);
            ingestionLines.save(line);
        }

        var summaryParts = new ArrayList<String>();
        if (priceIncreaseCount > 0) summaryParts.add(priceIncreaseCount + " dòng có đơn giá nhập tăng so với lần trước.");
        if (reviewNeededCount > 0) summaryParts.add(reviewNeededCount + " dòng cần Quản lý xác nhận lại mã SKU.");
        if (extracted.note() != null && !extracted.note().isBlank()) summaryParts.add(extracted.note());
        ing.warningSummary = summaryParts.isEmpty() ? null : truncate(String.join(" ", summaryParts), 1000);
        ingestions.flush();

        audit.record(actorName, "RECEIPT_INGESTED", "RECEIPT_INGESTION", ing.id,
                "Tự động tạo phiếu nhập nháp #" + ing.id + " từ tệp " + ing.fileName + " (" + ing.engineUsed + ")");
        return ing.id;
    }

    /** Quản lý duyệt phiếu nháp: gọi StockService.createImport() để tạo phiếu nhập thật & cộng tồn kho nguyên tử. */
    @Transactional
    public IngestionView approve(String actorName, long id, ApproveInput in) {
        var actor = accounts.findByAccountName(actorName)
                .orElseThrow(() -> ApiException.forbidden("Tài khoản không tồn tại."));
        var ing = ingestions.findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu giao hàng tạm."));
        if (ing.status != ReceiptIngestion.Status.DRAFT)
            throw ApiException.conflict("Phiếu giao hàng này đã được xử lý trước đó.");

        Long warehouseId = in != null && in.warehouseId() != null
                ? in.warehouseId()
                : (ing.targetWarehouse != null ? ing.targetWarehouse.id : defaultReceivingWarehouse().id);
        Long supplierId = in != null && in.supplierId() != null
                ? in.supplierId()
                : (ing.matchedSupplier != null ? ing.matchedSupplier.id : null);

        List<StockService.ImportLineInput> finalLines;
        if (in != null && in.lines() != null && !in.lines().isEmpty()) {
            finalLines = new ArrayList<>(in.lines().size());
            for (var li : in.lines()) {
                if (li.skuId() == null)
                    throw ApiException.badRequest("Mọi dòng hàng phải được chọn mã SKU trước khi duyệt nhập kho.");
                if (li.quantity() <= 0)
                    throw ApiException.badRequest("Số lượng nhập phải lớn hơn 0.");
                if (li.unitCost() == null || li.unitCost().signum() < 0)
                    throw ApiException.badRequest("Đơn giá nhập không hợp lệ.");
                finalLines.add(new StockService.ImportLineInput(li.skuId(), li.quantity(), li.unitCost()));
            }
        } else {
            var stored = ingestionLines.findByIngestionIdOrderByIdAsc(ing.id);
            if (stored.isEmpty()) throw ApiException.badRequest("Phiếu nháp chưa có dòng hàng nào.");
            finalLines = new ArrayList<>(stored.size());
            for (var sl : stored) {
                if (sl.matchedSku == null)
                    throw ApiException.badRequest("Dòng \"" + sl.rawName + "\" chưa khớp mã SKU. Vui lòng chọn SKU trước khi duyệt.");
                finalLines.add(new StockService.ImportLineInput(sl.matchedSku.id, sl.quantity, sl.unitCost));
            }
        }

        String note = in != null && in.note() != null && !in.note().isBlank()
                ? in.note().trim()
                : "Duyệt từ phiếu AI không chạm #" + ing.id + " (" + ing.fileName + ")";
        var createdImport = stock.createImport(actorName,
                new StockService.ImportInput(supplierId, warehouseId, note, finalLines));

        ing.approvedReceipt = importReceipts.findById(createdImport.id()).orElse(null);
        ing.targetWarehouse = warehouses.findById(warehouseId).orElse(ing.targetWarehouse);
        ing.matchedSupplier = supplierId == null ? null : suppliers.findById(supplierId).orElse(ing.matchedSupplier);
        ing.status = ReceiptIngestion.Status.APPROVED;
        ing.handledBy = actor;
        ing.handledAt = Instant.now();
        ingestions.flush();

        audit.record(actorName, "RECEIPT_APPROVE", "RECEIPT_INGESTION", ing.id,
                "Duyệt phiếu AI #" + ing.id + " thành phiếu nhập kho #" + createdImport.id());
        var result = view(ing);
        sseHub.broadcast("RECEIPT_APPROVED", result);
        return result;
    }

    @Transactional
    public IngestionView reject(String actorName, long id) {
        var actor = accounts.findByAccountName(actorName)
                .orElseThrow(() -> ApiException.forbidden("Tài khoản không tồn tại."));
        var ing = ingestions.findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu giao hàng tạm."));
        if (ing.status != ReceiptIngestion.Status.DRAFT)
            throw ApiException.conflict("Phiếu giao hàng này đã được xử lý trước đó.");
        ing.status = ReceiptIngestion.Status.REJECTED;
        ing.handledBy = actor;
        ing.handledAt = Instant.now();
        ingestions.flush();
        audit.record(actorName, "RECEIPT_REJECT", "RECEIPT_INGESTION", ing.id,
                "Từ chối phiếu giao hàng AI #" + ing.id + " (" + ing.fileName + ")");
        return view(ing);
    }

    private Warehouse defaultReceivingWarehouse() {
        return warehouses.findFirstByTypeOrderByIdAsc(Warehouse.Type.CENTRAL)
                .orElseGet(stock::storeWarehouse);
    }

    private record SkuMatch(Sku sku, ReceiptIngestionLine.Confidence confidence) {}

    private static SkuMatch matchSku(String codeHint, String rawName, List<Sku> activeSkus) {
        if (activeSkus.isEmpty()) return new SkuMatch(null, ReceiptIngestionLine.Confidence.LOW);
        if (codeHint != null && !codeHint.isBlank()) {
            String trimmed = codeHint.trim();
            for (var s : activeSkus) {
                if (s.code.equalsIgnoreCase(trimmed)) {
                    return new SkuMatch(s, ReceiptIngestionLine.Confidence.HIGH);
                }
            }
        }
        String normRaw = ReceiptVisionExtractor.normalize(rawName);
        for (var s : activeSkus) {
            if (!s.code.isBlank() && normRaw.contains(ReceiptVisionExtractor.normalize(s.code))) {
                return new SkuMatch(s, ReceiptIngestionLine.Confidence.HIGH);
            }
        }
        Sku best = null;
        double bestScore = 0.0;
        for (var s : activeSkus) {
            String full = ReceiptVisionExtractor.normalize(s.product.name + " " + s.variant);
            double score = Math.max(
                    ReceiptVisionExtractor.tokenOverlap(normRaw, full),
                    ReceiptVisionExtractor.tokenOverlap(normRaw, ReceiptVisionExtractor.normalize(s.product.name)));
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        if (best != null && bestScore >= 0.65) return new SkuMatch(best, ReceiptIngestionLine.Confidence.HIGH);
        if (best != null && bestScore >= 0.34) return new SkuMatch(best, ReceiptIngestionLine.Confidence.LOW);
        return new SkuMatch(null, ReceiptIngestionLine.Confidence.LOW);
    }

    private static Supplier matchSupplier(String rawSupplier, List<Supplier> allSuppliers) {
        if (rawSupplier == null || rawSupplier.isBlank() || allSuppliers.isEmpty()) return null;
        String norm = ReceiptVisionExtractor.normalize(rawSupplier);
        Supplier best = null;
        double bestScore = 0.0;
        for (var s : allSuppliers) {
            double score = ReceiptVisionExtractor.tokenOverlap(norm, ReceiptVisionExtractor.normalize(s.name));
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return bestScore >= 0.34 ? best : null;
    }

    private IngestionView view(ReceiptIngestion r) {
        var lineViews = ingestionLines.findByIngestionIdOrderByIdAsc(r.id).stream()
                .map(IngestionLineView::of).toList();
        return new IngestionView(
                r.id, r.fileName, r.fileSha256, r.supplierNameRaw,
                r.matchedSupplier == null ? null : r.matchedSupplier.id,
                r.matchedSupplier == null ? null : r.matchedSupplier.name,
                r.targetWarehouse == null ? null : r.targetWarehouse.id,
                r.targetWarehouse == null ? null : r.targetWarehouse.code,
                r.targetWarehouse == null ? null : r.targetWarehouse.name,
                r.engineUsed, r.status, r.warningSummary,
                r.approvedReceipt == null ? null : r.approvedReceipt.id,
                r.handledBy == null ? null : r.handledBy.accountName,
                r.createdAt, r.handledAt, lineViews);
    }

    public static boolean hasAllowedExtension(String fileName) {
        if (fileName == null) return false;
        String lower = fileName.trim().toLowerCase(Locale.ROOT);
        return ALLOWED_EXT.stream().anyMatch(lower::endsWith);
    }

    private static String sanitizeFileName(String name) {
        String base = Path.of(name).getFileName().toString();
        return base.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static void moveQuietly(Path source, Path targetDir, String prefix) {
        try {
            if (source != null && Files.exists(source)) {
                Files.createDirectories(targetDir);
                Path dest = targetDir.resolve(prefix + System.currentTimeMillis() + "_"
                        + sanitizeFileName(source.getFileName().toString()));
                Files.move(source, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {}
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
