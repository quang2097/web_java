package com.supermarket.modules.pos;

import com.supermarket.common.ApiException;
import com.supermarket.domain.*;
import com.supermarket.modules.stock.StockService;
import com.supermarket.repository.*;
import com.supermarket.service.InventoryService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Quét mã hàng, giữ/sửa đơn nháp (Hold Bill), tra cứu/đăng ký hội viên tích điểm,
 * tính chiết khấu % + điểm + thuế GTGT (VAT) và chốt thanh toán tiền mặt / chuyển khoản QR.
 */
@Service
public class PosService {
    private final InvoiceRepository invoices;
    private final InvoiceLineRepository lines;
    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;
    private final PosShiftRepository posShifts;
    private final SkuRepository skus;
    private final AccountRepository accounts;
    private final CustomerRepository customers;
    private final InventoryRepository inventory;
    private final InventoryService inventoryService;
    private final StockService stock;
    private final PosShiftService shiftService;
    private final String bankId, accountNo, accountName;
    private final boolean sandboxEnabled;
    private final long earnUnitVnd, redeemPointVnd;
    private final int staffMaxDiscountPercent;
    private final BigDecimal maxCashChange;

    public PosService(InvoiceRepository invoices, InvoiceLineRepository lines, PaymentRepository payments,
                      PaymentAttemptRepository attempts, PosShiftRepository posShifts,
                      SkuRepository skus, AccountRepository accounts, CustomerRepository customers,
                      InventoryRepository inventory, InventoryService inventoryService,
                      StockService stock, PosShiftService shiftService,
                      @Value("${app.payment.bank-id:}") String bankId,
                      @Value("${app.payment.account-no:}") String accountNo,
                      @Value("${app.payment.account-name:}") String accountName,
                      @Value("${app.payment.sandbox-enabled:true}") boolean sandboxEnabled,
                      @Value("${app.loyalty.earn-unit-vnd:100000}") long earnUnitVnd,
                      @Value("${app.loyalty.redeem-point-vnd:1000}") long redeemPointVnd,
                      @Value("${app.pos.staff-max-discount-percent:20}") int staffMaxDiscountPercent,
                      @Value("${app.pos.max-cash-change-vnd:5000000}") long maxCashChangeVnd) {
        this.staffMaxDiscountPercent = Math.min(Math.max(staffMaxDiscountPercent, 0), 100);
        this.maxCashChange = BigDecimal.valueOf(Math.max(maxCashChangeVnd, 0L));
        this.invoices = invoices; this.lines = lines; this.payments = payments;
        this.attempts = attempts; this.posShifts = posShifts;
        this.skus = skus; this.accounts = accounts; this.customers = customers;
        this.inventory = inventory; this.inventoryService = inventoryService;
        this.stock = stock; this.shiftService = shiftService;
        this.bankId = bankId; this.accountNo = accountNo; this.accountName = accountName;
        this.sandboxEnabled = sandboxEnabled;
        this.earnUnitVnd = Math.max(earnUnitVnd, 1L);
        this.redeemPointVnd = Math.max(redeemPointVnd, 1L);
    }

    public record CartLine(Long skuId, int quantity) {}
    public record CreateInvoice(List<CartLine> lines, String customerName, String customerPhone,
                                Integer discountPercent, Integer redeemPoints) {
        public CreateInvoice(List<CartLine> lines, String customerName, String customerPhone) {
            this(lines, customerName, customerPhone, null, null);
        }
    }
    public record PayRequest(Payment.Method method, BigDecimal received, String transferRef) {}
    public record CreateCustomerInput(String fullName, String phone) {}
    public record CustomerView(Long id, String fullName, String phone, int points) {
        static CustomerView of(Customer c) { return new CustomerView(c.id, c.fullName, c.phone, c.points); }
    }

    public record LineView(Long skuId, String code, String name, String unit, int quantity,
                           BigDecimal unitPrice, int vatRate, BigDecimal amount) {}
    public record PaymentView(Payment.Method method, BigDecimal amount, BigDecimal received,
                              BigDecimal changeAmount, String transferRef) {}
    public record InvoiceView(Long id, String code, Invoice.Status status, Instant createdAt, Instant paidAt,
                              String cashier, Long warehouseId, String warehouseCode, String warehouseName,
                              Long shiftId, String shiftCode,
                              String customerName, String customerPhone, Integer customerPoints,
                              BigDecimal subtotal, int discountPercent, BigDecimal discountAmount,
                              int pointsRedeemed, int pointsEarned, BigDecimal vatAmount, BigDecimal total,
                              List<LineView> lines, PaymentView payment, String transferContent, String qrUrl) {}

    static String code(long id) { return "HD" + String.format("%06d", id); }

    private Account account(String name) {
        return accounts.findByAccountName(name).orElseThrow(() -> ApiException.forbidden("Tài khoản không tồn tại."));
    }

    /**
     * Thu ngân (STAFF) chỉ được xem/sửa/thu tiền/hủy hóa đơn thuộc cửa hàng mình đang làm việc
     * (ca đang mở -> kho trực thuộc -> cửa hàng mặc định). Quản lý và Quản trị viên giám sát toàn chuỗi.
     */
    void assertInvoiceAccess(String actorName, Invoice invoice) {
        var actor = account(actorName);
        if (actor.role != Role.STAFF) return;
        var activeWarehouse = shiftService.resolveActiveWarehouse(actor).warehouse();
        var invoiceWarehouse = invoice.warehouse != null ? invoice.warehouse : stock.storeWarehouse();
        if (!invoiceWarehouse.id.equals(activeWarehouse.id))
            throw ApiException.forbidden("Hóa đơn này thuộc cửa hàng khác, bạn không có quyền thao tác.");
    }

    private Invoice accessibleInvoice(String actorName, long invoiceId) {
        var invoice = invoices.findWithDetailsById(invoiceId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy hoá đơn."));
        assertInvoiceAccess(actorName, invoice);
        return invoice;
    }

    /** Mức chiết khấu tối đa theo vai trò: thu ngân bị giới hạn, quản lý/quản trị được tới 100%. */
    public int maxDiscountPercent(Role role) { return role == Role.STAFF ? staffMaxDiscountPercent : 100; }

    // ---- Hội viên tích điểm tại quầy ----

    @Transactional(readOnly = true)
    public List<CustomerView> searchCustomers(String q) {
        return customers.search(q == null ? "" : q.trim(), PageRequest.of(0, 30)).stream()
                .map(CustomerView::of).toList();
    }

    @Transactional
    public CustomerView createCustomer(CreateCustomerInput in) {
        if (in.fullName() == null || in.fullName().isBlank() || in.fullName().trim().length() > 120)
            throw ApiException.badRequest("Họ tên hội viên không hợp lệ.");
        var p = validatePhone(in.phone());
        if (customers.existsByPhone(p))
            throw ApiException.conflict("Số điện thoại này đã được đăng ký hội viên.");
        var c = new Customer();
        c.fullName = in.fullName().trim();
        c.phone = p;
        c.points = 0;
        return CustomerView.of(customers.save(c));
    }

    // ---- Đơn nháp (Hold Bill) & Tính tiền POS (TDD 5.1) ----

    @Transactional
    public InvoiceView createInvoice(String cashierName, CreateInvoice in) {
        var actor = account(cashierName);
        var ctx = shiftService.resolveActiveWarehouse(actor);
        var invoice = new Invoice();
        invoice.employee = actor.employee;
        invoice.warehouse = ctx.warehouse();
        invoice.shift = ctx.shift();
        invoices.save(invoice);
        populateDraftLinesAndTotals(invoice, in, maxDiscountPercent(actor.role));
        return view(invoice);
    }

    @Transactional
    public InvoiceView updateDraftInvoice(String actorName, long invoiceId, CreateInvoice in) {
        var actor = account(actorName);
        var existing = accessibleInvoice(actorName, invoiceId);
        if (existing.status != Invoice.Status.DRAFT)
            throw ApiException.conflict("Chỉ sửa được hoá đơn nháp chưa thanh toán.");
        attempts.cancelPendingForInvoice(invoiceId);
        lines.deleteByInvoiceId(invoiceId);

        var invoice = invoices.findWithDetailsById(invoiceId).orElseThrow();
        if (invoice.warehouse == null) {
            var ctx = shiftService.resolveActiveWarehouse(actor);
            invoice.warehouse = ctx.warehouse();
            invoice.shift = ctx.shift();
        }
        populateDraftLinesAndTotals(invoice, in, maxDiscountPercent(actor.role));
        invoices.flush();
        return view(invoice);
    }

    @Transactional
    public List<InvoiceView> listDrafts(String actorName) {
        var actor = account(actorName);
        var ctx = shiftService.resolveActiveWarehouse(actor);
        return invoices.findDraftsForWarehouse(ctx.warehouse().id).stream().map(this::view).toList();
    }

    private void populateDraftLinesAndTotals(Invoice invoice, CreateInvoice in, int maxDiscountPercent) {
        if (in.lines() == null || in.lines().isEmpty()) throw ApiException.badRequest("Giỏ hàng đang trống.");
        int pct = in.discountPercent() == null ? 0 : in.discountPercent();
        if (pct < 0 || pct > 100) throw ApiException.badRequest("Chiết khấu phần trăm phải nằm trong khoảng 0 đến 100.");
        if (pct > maxDiscountPercent)
            throw ApiException.forbidden("Thu ngân chỉ được chiết khấu tối đa " + maxDiscountPercent
                    + "%. Mức cao hơn cần Quản lý cửa hàng thực hiện.");
        int requestedPoints = in.redeemPoints() == null ? 0 : in.redeemPoints();
        if (requestedPoints < 0) throw ApiException.badRequest("Số điểm sử dụng không hợp lệ.");

        var merged = new LinkedHashMap<Long, Integer>();
        for (var l : in.lines()) {
            if (l.skuId() == null || l.quantity() <= 0 || l.quantity() > 9999)
                throw ApiException.badRequest("Số lượng không hợp lệ.");
            merged.merge(l.skuId(), l.quantity(), Integer::sum);
        }

        var cust = customer(in.customerName(), in.customerPhone());
        if (requestedPoints > 0) {
            if (cust == null) throw ApiException.badRequest("Cần chọn khách hàng hội viên để dùng điểm tích lũy.");
            if (cust.points < requestedPoints)
                throw ApiException.badRequest("Khách hàng không đủ điểm tích lũy (hiện có " + cust.points + " điểm).");
        }
        invoice.customer = cust;

        var wh = invoice.warehouse != null ? invoice.warehouse : stock.storeWarehouse();
        var savedLines = new ArrayList<InvoiceLine>(merged.size());
        var subtotal = BigDecimal.ZERO;
        for (var e : merged.entrySet()) {
            var sku = skus.findById(e.getKey()).orElseThrow(() -> ApiException.badRequest("Mặt hàng không tồn tại."));
            if (!sku.product.active) throw ApiException.badRequest(sku.product.name + " đã ngừng kinh doanh.");
            int available = inventory.findByWarehouseIdAndSkuId(wh.id, sku.id).map(i -> i.quantity).orElse(0);
            if (available < e.getValue())
                throw ApiException.conflict("Không đủ hàng tại " + wh.code + ": "
                        + (sku.product.name + " " + sku.variant).trim() + " (còn " + available + ").");
            var line = new InvoiceLine();
            line.invoice = invoice;
            line.sku = sku;
            line.quantity = e.getValue();
            line.unitPrice = sku.unitPrice;
            line.vatRate = sku.vatRate;
            lines.save(line);
            savedLines.add(line);
            subtotal = subtotal.add(sku.unitPrice.multiply(BigDecimal.valueOf(e.getValue())));
        }

        var percentDiscount = subtotal.multiply(BigDecimal.valueOf(pct))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP);
        var remainingAfterPct = subtotal.subtract(percentDiscount).max(BigDecimal.ZERO);
        int maxRedeemable = remainingAfterPct.divideToIntegralValue(BigDecimal.valueOf(redeemPointVnd)).intValue();
        int pointsRedeemed = Math.min(requestedPoints, maxRedeemable);
        var pointsDiscount = BigDecimal.valueOf((long) pointsRedeemed * redeemPointVnd);
        var discountAmount = subtotal.min(percentDiscount.add(pointsDiscount));
        var netSubtotal = subtotal.subtract(discountAmount);

        var vatAmount = BigDecimal.ZERO;
        if (subtotal.signum() > 0 && netSubtotal.signum() > 0) {
            for (var line : savedLines) {
                if (line.vatRate <= 0) continue;
                var lineGross = line.unitPrice.multiply(BigDecimal.valueOf(line.quantity));
                var lineNet = lineGross.multiply(netSubtotal).divide(subtotal, 4, RoundingMode.HALF_UP);
                var lineVat = lineNet.multiply(BigDecimal.valueOf(line.vatRate))
                        .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP);
                vatAmount = vatAmount.add(lineVat);
            }
        }

        var total = netSubtotal.add(vatAmount);
        int pointsEarned = cust == null ? 0
                : total.divideToIntegralValue(BigDecimal.valueOf(earnUnitVnd)).intValue();

        invoice.subtotal = subtotal;
        invoice.discountPercent = pct;
        invoice.discountAmount = discountAmount;
        invoice.pointsRedeemed = pointsRedeemed;
        invoice.pointsEarned = pointsEarned;
        invoice.vatAmount = vatAmount;
        invoice.total = total;
    }

    private Customer customer(String name, String phone) {
        if (phone == null || phone.isBlank()) return null;
        var p = validatePhone(phone);
        return customers.findFirstByPhone(p).map(existing -> {
            if (name != null && !name.isBlank() && existing.fullName.startsWith("Khách hàng ")) {
                existing.fullName = name.trim();
            }
            return existing;
        }).orElseGet(() -> {
            var c = new Customer();
            c.phone = p;
            c.fullName = name == null || name.isBlank() ? "Khách hàng " + p : name.trim();
            return customers.save(c);
        });
    }

    private static String validatePhone(String phone) {
        if (phone == null || phone.isBlank()) throw ApiException.badRequest("Số điện thoại không được để trống.");
        var p = phone.trim();
        // Tối đa một dấu + ở đầu, phần còn lại là chữ số (cho phép dấu cách), gồm 8-15 chữ số thực.
        int digits = p.replaceAll("[^0-9]", "").length();
        if (!p.matches("\\+?[0-9 ]{8,20}") || digits < 8 || digits > 15)
            throw ApiException.badRequest("Số điện thoại khách hàng không hợp lệ.");
        return p;
    }

    // ---- Thanh toán & Chốt kho / Điểm / Ca trực nguyên tử ----

    @Transactional
    public InvoiceView pay(String actorName, long invoiceId, PayRequest in) {
        var invoice = accessibleInvoice(actorName, invoiceId);
        if (invoice.status != Invoice.Status.DRAFT)
            throw ApiException.conflict("Hoá đơn đã được thanh toán hoặc đã huỷ.");
        if (in.method() == null) throw ApiException.badRequest("Chọn phương thức thanh toán.");
        var received = in.method() == Payment.Method.TRANSFER ? invoice.total : in.received();
        if (received == null || received.compareTo(invoice.total) < 0)
            throw ApiException.badRequest("Số tiền khách đưa chưa đủ.");
        if (received.subtract(invoice.total).compareTo(maxCashChange) > 0)
            throw ApiException.badRequest("Tiền thừa trả khách vượt quá " + maxCashChange.toPlainString()
                    + " VND. Vui lòng kiểm tra lại số tiền khách đưa.");

        attempts.cancelPendingForInvoice(invoice.id);
        var invoiceReloaded = invoices.findWithDetailsById(invoiceId).orElseThrow();
        String ref = in.method() == Payment.Method.TRANSFER
                ? (in.transferRef() != null && !in.transferRef().isBlank() ? in.transferRef().trim() : transferContent(invoiceReloaded))
                : null;
        settleInvoice(invoiceReloaded, in.method(), received, ref);
        return view(invoiceReloaded);
    }

    /**
     * Trừ tồn kho theo kho của hóa đơn (@Version), cộng/trừ điểm hội viên (@Version),
     * ghi bảng payments, cộng doanh thu vào ca trực và chuyển hóa đơn sang PAID trong cùng 1 transaction.
     */
    @Transactional
    public void settleInvoice(Invoice invoice, Payment.Method method, BigDecimal received, String transferRef) {
        if (invoice.status != Invoice.Status.DRAFT)
            throw ApiException.conflict("Hoá đơn đã được thanh toán hoặc đã huỷ.");
        var wh = invoice.warehouse != null ? invoice.warehouse : stock.storeWarehouse();
        for (var line : lines.findByInvoiceIdOrderByIdAsc(invoice.id)) {
            var row = inventory.findByWarehouseIdAndSkuId(wh.id, line.sku.id)
                    .orElseThrow(() -> ApiException.conflict("Không đủ hàng: " + line.sku.product.name));
            try {
                inventoryService.decreaseStock(row.id, line.quantity);
            } catch (IllegalStateException e) {
                throw ApiException.conflict("Không đủ hàng tại " + wh.code + ": "
                        + (line.sku.product.name + " " + line.sku.variant).trim() + " (còn " + row.quantity + ").");
            }
        }

        if (invoice.customer != null) {
            var c = customers.findById(invoice.customer.id).orElseThrow();
            if (c.points < invoice.pointsRedeemed) {
                throw ApiException.conflict("Khách hàng không còn đủ điểm tích lũy để thanh toán đơn này.");
            }
            c.points = c.points - invoice.pointsRedeemed + invoice.pointsEarned;
            invoice.customer = c;
            customers.flush();
        }

        var p = new Payment();
        p.invoice = invoice;
        p.method = method;
        p.amount = invoice.total;
        p.received = received;
        p.changeAmount = received.subtract(invoice.total);
        p.transferRef = transferRef;
        payments.save(p);

        if (invoice.shift != null) {
            posShifts.findById(invoice.shift.id).filter(s -> s.status == PosShift.Status.OPEN).ifPresent(s -> {
                if (method == Payment.Method.CASH) {
                    s.cashSales = s.cashSales.add(invoice.total);
                    s.expectedCash = s.openingCash.add(s.cashSales);
                } else {
                    s.transferSales = s.transferSales.add(invoice.total);
                }
            });
        }

        invoice.status = Invoice.Status.PAID;
        invoice.paidAt = Instant.now();
        invoices.flush();
    }

    @Transactional
    public InvoiceView cancel(String actorName, long invoiceId) {
        var existing = accessibleInvoice(actorName, invoiceId);
        if (existing.status != Invoice.Status.DRAFT)
            throw ApiException.conflict("Chỉ huỷ được hoá đơn chưa thanh toán.");
        attempts.cancelPendingForInvoice(invoiceId);
        var invoice = invoices.findWithDetailsById(invoiceId).orElseThrow();
        invoice.status = Invoice.Status.CANCELLED;
        invoices.flush();
        return view(invoice);
    }

    @Transactional(readOnly = true)
    public InvoiceView get(String actorName, long id) {
        return view(accessibleInvoice(actorName, id));
    }

    @Transactional(readOnly = true)
    public List<InvoiceView> recent(int limit) {
        return invoices.findRecent(PageRequest.of(0, Math.min(Math.max(limit, 1), 200))).stream().map(this::view).toList();
    }

    public record PaymentConfig(boolean qrEnabled, String bankId, String accountNo, String accountName,
                                boolean sandboxEnabled, long earnUnitVnd, long redeemPointVnd,
                                int maxDiscountPercent, BigDecimal maxCashChangeVnd) {}
    public PaymentConfig paymentConfig(String actorName) {
        return new PaymentConfig(qrEnabled(), bankId, accountNo, accountName, sandboxEnabled, earnUnitVnd, redeemPointVnd,
                maxDiscountPercent(account(actorName).role), maxCashChange);
    }
    public boolean qrEnabled() { return !bankId.isBlank() && !accountNo.isBlank(); }

    static String transferContent(Invoice i) { return "THANHTOAN " + code(i.id); }

    public String buildQrImageUrl(BigDecimal amount, String addInfo) {
        if (!qrEnabled()) return null;
        var enc = (java.util.function.Function<String, String>) s -> URLEncoder.encode(s, StandardCharsets.UTF_8);
        return "https://img.vietqr.io/image/" + enc.apply(bankId) + "-" + enc.apply(accountNo) + "-compact2.png?amount="
                + amount.setScale(0, RoundingMode.HALF_UP).toBigInteger()
                + "&addInfo=" + enc.apply(addInfo)
                + "&accountName=" + enc.apply(accountName);
    }

    private String qrUrl(Invoice i) {
        if (!qrEnabled() || i.status != Invoice.Status.DRAFT) return null;
        return buildQrImageUrl(i.total, transferContent(i));
    }

    InvoiceView view(Invoice i) {
        var lineViews = lines.findByInvoiceIdOrderByIdAsc(i.id).stream().map(l -> new LineView(l.sku.id, l.sku.code,
                (l.sku.product.name + " " + l.sku.variant).trim(), l.sku.unit, l.quantity, l.unitPrice, l.vatRate,
                l.unitPrice.multiply(BigDecimal.valueOf(l.quantity)))).toList();
        var payment = payments.findByInvoiceId(i.id)
                .map(p -> new PaymentView(p.method, p.amount, p.received, p.changeAmount, p.transferRef)).orElse(null);
        return new InvoiceView(i.id, code(i.id), i.status, i.createdAt, i.paidAt, i.employee.fullName,
                i.warehouse == null ? null : i.warehouse.id,
                i.warehouse == null ? null : i.warehouse.code,
                i.warehouse == null ? null : i.warehouse.name,
                i.shift == null ? null : i.shift.id,
                i.shift == null ? null : i.shift.code,
                i.customer == null ? null : i.customer.fullName,
                i.customer == null ? null : i.customer.phone,
                i.customer == null ? null : i.customer.points,
                i.subtotal, i.discountPercent, i.discountAmount,
                i.pointsRedeemed, i.pointsEarned, i.vatAmount, i.total,
                lineViews, payment, transferContent(i), qrUrl(i));
    }
}