package com.supermarket.modules.pos;

import com.supermarket.common.ApiException;
import com.supermarket.domain.*;
import com.supermarket.modules.audit.AuditService;
import com.supermarket.modules.stock.StockService;
import com.supermarket.repository.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Quản lý ca làm việc thu ngân & kiểm quỹ tiền mặt tại quầy, kèm chuỗi suy luận kho tác nghiệp 3 lớp (TDD 5.1):
 * 1. Ca OPEN hiện tại của nhân viên -> 2. Kho trực thuộc (employee.defaultWarehouse) -> 3. Kho RETAIL đầu tiên.
 */
@Service
public class PosShiftService {
    private final PosShiftRepository shifts;
    private final WarehouseRepository warehouses;
    private final AccountRepository accounts;
    private final PaymentRepository payments;
    private final StockService stock;
    private final AuditService audit;

    public PosShiftService(PosShiftRepository shifts, WarehouseRepository warehouses, AccountRepository accounts,
                           PaymentRepository payments, StockService stock, AuditService audit) {
        this.shifts = shifts; this.warehouses = warehouses; this.accounts = accounts;
        this.payments = payments; this.stock = stock; this.audit = audit;
    }

    public record ActiveContext(Warehouse warehouse, PosShift shift) {}
    public record OpenShiftInput(Long warehouseId, BigDecimal openingCash, String note) {}
    public record CloseShiftInput(BigDecimal closingCashActual, String note) {}

    public record ShiftView(Long id, String code, Long employeeId, String employeeName,
                            Long warehouseId, String warehouseCode, String warehouseName,
                            BigDecimal openingCash, BigDecimal cashSales, BigDecimal transferSales,
                            BigDecimal expectedCash, BigDecimal closingCashActual, BigDecimal cashDifference,
                            PosShift.Status status, String note, Instant openedAt, Instant closedAt) {}

    @Transactional
    public ActiveContext resolveActiveWarehouse(Account actor) {
        var open = shifts.findFirstByEmployeeIdAndStatusOrderByOpenedAtDesc(actor.employee.id, PosShift.Status.OPEN);
        if (open.isPresent()) return new ActiveContext(open.get().warehouse, open.get());
        if (actor.employee.defaultWarehouse != null) return new ActiveContext(actor.employee.defaultWarehouse, null);
        return new ActiveContext(stock.storeWarehouse(), null);
    }

    @Transactional(readOnly = true)
    public Optional<ShiftView> currentShift(String accountName) {
        var actor = account(accountName);
        return shifts.findFirstByEmployeeIdAndStatusOrderByOpenedAtDesc(actor.employee.id, PosShift.Status.OPEN)
                .map(this::liveView);
    }

    @Transactional(readOnly = true)
    public List<ShiftView> recentShifts() {
        return shifts.findRecent(PageRequest.of(0, 30)).stream().map(this::liveView).toList();
    }

    @Transactional
    public ShiftView openShift(String accountName, OpenShiftInput in) {
        var actor = account(accountName);
        if (shifts.findFirstByEmployeeIdAndStatusOrderByOpenedAtDesc(actor.employee.id, PosShift.Status.OPEN).isPresent())
            throw ApiException.conflict("Bạn đang có một ca làm việc chưa kết ca.");
        var opening = in.openingCash() == null ? BigDecimal.ZERO : in.openingCash();
        if (opening.signum() < 0) throw ApiException.badRequest("Tiền mặt đầu ca không được âm.");

        Warehouse wh;
        if (in.warehouseId() != null) {
            wh = warehouses.findById(in.warehouseId()).orElseThrow(() -> ApiException.badRequest("Cửa hàng không tồn tại."));
        } else if (actor.employee.defaultWarehouse != null) {
            wh = actor.employee.defaultWarehouse;
        } else {
            wh = stock.storeWarehouse();
        }
        if (wh.type != Warehouse.Type.RETAIL)
            throw ApiException.badRequest("Chỉ được mở ca thu ngân tại cửa hàng bán lẻ (RETAIL), không mở tại kho tổng.");
        // Thu ngân đã được phân công cửa hàng thì chỉ được mở ca tại đúng cửa hàng đó.
        if (actor.role == Role.STAFF && actor.employee.defaultWarehouse != null
                && !actor.employee.defaultWarehouse.id.equals(wh.id))
            throw ApiException.forbidden("Bạn chỉ được mở ca tại cửa hàng được phân công: "
                    + actor.employee.defaultWarehouse.code + ".");

        var s = new PosShift();
        s.code = "CA-TMP-" + UUID.randomUUID().toString().substring(0, 8);
        s.employee = actor.employee;
        s.warehouse = wh;
        s.openingCash = opening;
        s.expectedCash = opening;
        s.status = PosShift.Status.OPEN;
        s.note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        shifts.saveAndFlush(s);
        s.code = "CA" + String.format("%06d", s.id);
        shifts.flush();

        audit.record(accountName, "SHIFT_OPEN", "POS_SHIFT", s.code,
                "Mở ca " + s.code + " tại " + wh.code + " với quỹ đầu ca " + opening.toPlainString() + " VND");
        return liveView(s);
    }

    @Transactional
    public ShiftView closeShift(String accountName, long shiftId, CloseShiftInput in) {
        var actor = account(accountName);
        var s = shifts.findWithDetailsById(shiftId).orElseThrow(() -> ApiException.notFound("Không tìm thấy ca làm việc."));
        if (s.status != PosShift.Status.OPEN) throw ApiException.conflict("Ca làm việc này đã được kết ca trước đó.");
        boolean owner = s.employee.id.equals(actor.employee.id);
        if (!owner && actor.role == Role.STAFF)
            throw ApiException.forbidden("Bạn chỉ được kết ca của chính mình.");
        if (in.closingCashActual() == null || in.closingCashActual().signum() < 0)
            throw ApiException.badRequest("Tiền mặt kiểm đếm thực tế không hợp lệ.");

        var cashSales = payments.sumByShiftIdAndMethod(s.id, Payment.Method.CASH);
        var transferSales = payments.sumByShiftIdAndMethod(s.id, Payment.Method.TRANSFER);
        var expected = s.openingCash.add(cashSales);
        var diff = in.closingCashActual().subtract(expected);

        s.cashSales = cashSales;
        s.transferSales = transferSales;
        s.expectedCash = expected;
        s.closingCashActual = in.closingCashActual();
        s.cashDifference = diff;
        s.status = PosShift.Status.CLOSED;
        s.closedAt = Instant.now();
        if (in.note() != null && !in.note().isBlank()) s.note = in.note().trim();
        shifts.flush();

        audit.record(accountName, "SHIFT_CLOSE", "POS_SHIFT", s.code,
                "Kết ca " + s.code + " tại " + s.warehouse.code + ": lý thuyết=" + expected.toPlainString()
                        + ", thực đếm=" + s.closingCashActual.toPlainString()
                        + ", chênh lệch=" + diff.toPlainString() + " VND");
        return view(s, cashSales, transferSales, expected);
    }

    private ShiftView liveView(PosShift s) {
        if (s.status == PosShift.Status.CLOSED) {
            return view(s, s.cashSales, s.transferSales, s.expectedCash);
        }
        var cash = payments.sumByShiftIdAndMethod(s.id, Payment.Method.CASH);
        var transfer = payments.sumByShiftIdAndMethod(s.id, Payment.Method.TRANSFER);
        return view(s, cash, transfer, s.openingCash.add(cash));
    }

    private static ShiftView view(PosShift s, BigDecimal cashSales, BigDecimal transferSales, BigDecimal expectedCash) {
        return new ShiftView(s.id, s.code, s.employee.id, s.employee.fullName,
                s.warehouse.id, s.warehouse.code, s.warehouse.name,
                s.openingCash, cashSales, transferSales, expectedCash,
                s.closingCashActual, s.cashDifference, s.status, s.note, s.openedAt, s.closedAt);
    }

    private Account account(String name) {
        return accounts.findByAccountName(name).orElseThrow(() -> ApiException.forbidden("Tài khoản không tồn tại."));
    }
}
