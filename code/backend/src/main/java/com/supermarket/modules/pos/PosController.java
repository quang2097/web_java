package com.supermarket.modules.pos;

import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/pos")
public class PosController {
    private final PosService service;
    private final PosShiftService shifts;
    private final QrPaymentService qrPayments;

    public PosController(PosService service, PosShiftService shifts, QrPaymentService qrPayments) {
        this.service = service;
        this.shifts = shifts;
        this.qrPayments = qrPayments;
    }

    // ---- Ca làm việc thu ngân & kiểm quỹ tiền mặt ----

    @GetMapping("/shifts/current")
    public ResponseEntity<PosShiftService.ShiftView> currentShift(@AuthenticationPrincipal Jwt jwt) {
        return shifts.currentShift(jwt.getSubject())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/shifts")
    public List<PosShiftService.ShiftView> recentShifts() { return shifts.recentShifts(); }

    @PostMapping("/shifts/open")
    public PosShiftService.ShiftView openShift(@AuthenticationPrincipal Jwt jwt,
                                               @RequestBody PosShiftService.OpenShiftInput r) {
        return shifts.openShift(jwt.getSubject(), r);
    }

    @PostMapping("/shifts/{id}/close")
    public PosShiftService.ShiftView closeShift(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                                @RequestBody PosShiftService.CloseShiftInput r) {
        return shifts.closeShift(jwt.getSubject(), id, r);
    }

    // ---- Hội viên tích điểm tại quầy ----

    @GetMapping("/customers")
    public List<PosService.CustomerView> customers(@RequestParam(defaultValue = "") String q) {
        return service.searchCustomers(q);
    }

    @PostMapping("/customers")
    public PosService.CustomerView createCustomer(@RequestBody PosService.CreateCustomerInput r) {
        return service.createCustomer(r);
    }

    // ---- Hóa đơn nháp (Hold Bill), Thanh toán tiền mặt & QR động ----

    @PostMapping("/invoices")
    public PosService.InvoiceView create(@AuthenticationPrincipal Jwt jwt, @RequestBody PosService.CreateInvoice r) {
        return service.createInvoice(jwt.getSubject(), r);
    }

    @PutMapping("/invoices/{id}")
    public PosService.InvoiceView updateDraft(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                              @RequestBody PosService.CreateInvoice r) {
        return service.updateDraftInvoice(jwt.getSubject(), id, r);
    }

    @GetMapping("/invoices/drafts")
    public List<PosService.InvoiceView> drafts(@AuthenticationPrincipal Jwt jwt) {
        return service.listDrafts(jwt.getSubject());
    }

    @PostMapping("/invoices/{id}/pay")
    public PosService.InvoiceView pay(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                      @RequestBody PosService.PayRequest r) {
        return service.pay(jwt.getSubject(), id, r);
    }

    @PostMapping("/invoices/{id}/qr-attempt")
    public QrPaymentService.QrAttemptView createQrAttempt(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return qrPayments.createQrAttempt(jwt.getSubject(), id);
    }

    @PostMapping("/payment-attempts/{ref}/simulate-webhook")
    public QrPaymentService.WebhookResponse simulateWebhook(@AuthenticationPrincipal Jwt jwt, @PathVariable String ref) {
        return qrPayments.simulateWebhook(jwt.getSubject(), ref);
    }

    @PostMapping("/invoices/{id}/cancel")
    public PosService.InvoiceView cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return service.cancel(jwt.getSubject(), id);
    }

    @GetMapping("/invoices/{id}")
    public PosService.InvoiceView get(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return service.get(jwt.getSubject(), id);
    }

    @GetMapping("/invoices")
    public List<PosService.InvoiceView> recent(@RequestParam(defaultValue = "50") int limit) {
        return service.recent(limit);
    }

    @GetMapping("/payment-config")
    public PosService.PaymentConfig paymentConfig(@AuthenticationPrincipal Jwt jwt) {
        return service.paymentConfig(jwt.getSubject());
    }
}