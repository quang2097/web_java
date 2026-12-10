package com.supermarket.modules.pos;

import org.springframework.web.bind.annotation.*;

/** Endpoint công khai nhận thông báo chuyển khoản QR tự động, xác thực chữ ký HMAC-SHA256. */
@RestController
public class PaymentWebhookController {
    private final QrPaymentService qrPayments;
    public PaymentWebhookController(QrPaymentService qrPayments) { this.qrPayments = qrPayments; }

    @PostMapping("/api/payments/webhook")
    public QrPaymentService.WebhookResponse webhook(
            @RequestHeader(value = QrPaymentService.SIGNATURE_HEADER, required = false) String signature,
            @RequestBody(required = false) byte[] rawBody) {
        return qrPayments.handleWebhook(rawBody, signature);
    }
}
