package com.supermarket.modules.pos;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supermarket.common.ApiException;
import com.supermarket.domain.*;
import com.supermarket.modules.audit.AuditService;
import com.supermarket.repository.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Đối soát thanh toán QR động qua bảng payment_attempts và Webhook ký HMAC-SHA256 xử lý Idempotent (TDD 5.2).
 * Khi tạo QR không khóa bảng inventory; chỉ khi Webhook hợp lệ mới mở transaction trừ kho + cộng điểm + chốt PAID.
 */
@Service
public class QrPaymentService {
    public static final String SIGNATURE_HEADER = "X-Payment-Signature";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PaymentAttemptRepository attempts;
    private final InvoiceRepository invoices;
    private final PosService posService;
    private final AuditService audit;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final String webhookSecret;
    private final boolean sandboxEnabled;

    public QrPaymentService(PaymentAttemptRepository attempts, InvoiceRepository invoices,
                            PosService posService, AuditService audit, ObjectMapper json,
                            PlatformTransactionManager txManager,
                            @Value("${app.payment.webhook-secret:marketchain-local-hmac-secret-2026}") String webhookSecret,
                            @Value("${app.payment.sandbox-enabled:true}") boolean sandboxEnabled) {
        if (webhookSecret == null || webhookSecret.isBlank())
            throw new IllegalArgumentException("PAYMENT_WEBHOOK_SECRET must not be blank");
        this.attempts = attempts; this.invoices = invoices;
        this.posService = posService; this.audit = audit; this.json = json;
        this.tx = new TransactionTemplate(txManager);
        this.webhookSecret = webhookSecret;
        this.sandboxEnabled = sandboxEnabled;
    }

    public record QrAttemptView(Long id, String merchantOrderRef, Long invoiceId, String invoiceCode,
                                BigDecimal amount, String qrPayload, String qrImageUrl,
                                PaymentAttempt.Status status, Instant createdAt, boolean sandboxEnabled) {}
    public record WebhookPayload(String merchantOrderRef, BigDecimal amount, String transactionId) {}
    public record WebhookResponse(String status, String merchantOrderRef, Long invoiceId, BigDecimal amount) {}

    /** Transaction ngắn: hủy attempt PENDING cũ và tạo mã đơn QR mới, không khóa bảng inventory. */
    @Transactional
    public QrAttemptView createQrAttempt(String actorName, long invoiceId) {
        var existing = invoices.findWithDetailsById(invoiceId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy hoá đơn."));
        posService.assertInvoiceAccess(actorName, existing);
        if (existing.status != Invoice.Status.DRAFT)
            throw ApiException.conflict("Chỉ tạo mã QR cho hoá đơn nháp chưa thanh toán.");

        attempts.cancelPendingForInvoice(invoiceId);
        var invoice = invoices.findWithDetailsById(invoiceId).orElseThrow();

        String ref = "MC-" + invoice.id + "-" + System.currentTimeMillis()
                + "-" + String.format("%04d", RANDOM.nextInt(10_000));
        String invoiceCode = PosService.code(invoice.id);
        String qrImageUrl = posService.buildQrImageUrl(invoice.total, ref);
        String payload = "VIETQR|ref=" + ref + "|invoice=" + invoiceCode + "|amount=" + invoice.total.toPlainString();

        var attempt = new PaymentAttempt();
        attempt.merchantOrderRef = ref;
        attempt.invoice = invoice;
        attempt.provider = "VIETQR";
        attempt.amount = invoice.total;
        attempt.qrPayload = qrImageUrl != null ? qrImageUrl : payload;
        attempt.status = PaymentAttempt.Status.PENDING;
        attempts.saveAndFlush(attempt);

        return new QrAttemptView(attempt.id, attempt.merchantOrderRef, invoice.id, invoiceCode,
                attempt.amount, payload, qrImageUrl, attempt.status, attempt.createdAt, sandboxEnabled);
    }

    /**
     * Xác thực chữ ký HMAC-SHA256 bằng MessageDigest.isEqual trước khi mở giao dịch CSDL.
     * Gọi lặp cùng một mã đơn đã PAID sẽ trả 200 OK {"status": "ALREADY_PROCESSED"} mà không trừ kho lần hai.
     */
    public WebhookResponse handleWebhook(byte[] rawBody, String signatureHeader) {
        verifySignatureOrThrow(rawBody, signatureHeader);
        WebhookPayload payload;
        try {
            payload = json.readValue(rawBody, WebhookPayload.class);
        } catch (IOException e) {
            throw ApiException.badRequest("Dữ liệu Webhook không đúng định dạng JSON.");
        }
        if (payload == null || payload.merchantOrderRef() == null || payload.merchantOrderRef().isBlank())
            throw ApiException.badRequest("Thiếu mã đơn thanh toán merchantOrderRef.");

        return tx.execute(status -> {
            var attempt = attempts.findWithInvoiceByMerchantOrderRef(payload.merchantOrderRef().trim())
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy mã giao dịch QR."));
            var invoice = attempt.invoice;
            if (attempt.status == PaymentAttempt.Status.PAID || invoice.status == Invoice.Status.PAID) {
                return new WebhookResponse("ALREADY_PROCESSED", attempt.merchantOrderRef, invoice.id, attempt.amount);
            }
            if (attempt.status != PaymentAttempt.Status.PENDING) {
                throw ApiException.conflict("Lượt thanh toán QR đã bị hủy hoặc hết hạn.");
            }
            if (payload.amount() == null
                    || payload.amount().compareTo(attempt.amount) != 0
                    || payload.amount().compareTo(invoice.total) != 0) {
                throw ApiException.badRequest("Số tiền đối soát không khớp với hóa đơn.");
            }

            String txRef = payload.transactionId() != null && !payload.transactionId().isBlank()
                    ? payload.transactionId().trim() : attempt.merchantOrderRef;
            posService.settleInvoice(invoice, Payment.Method.TRANSFER, invoice.total, txRef);
            attempt.status = PaymentAttempt.Status.PAID;
            attempt.paidAt = Instant.now();
            attempts.flush();

            audit.record(AuditService.SYSTEM, "QR_WEBHOOK_PAID", "INVOICE", PosService.code(invoice.id),
                    "Đối soát Webhook QR thành công mã " + attempt.merchantOrderRef
                            + " (" + attempt.amount.toPlainString() + " VND)");
            return new WebhookResponse("PAID", attempt.merchantOrderRef, invoice.id, attempt.amount);
        });
    }

    /** Sandbox Simulator cho demo/chấm bài offline: tự ký HMAC thật và đẩy qua cùng luồng handleWebhook. */
    public WebhookResponse simulateWebhook(String actorName, String merchantOrderRef) {
        if (!sandboxEnabled)
            throw ApiException.forbidden("Chế độ mô phỏng Webhook Sandbox đang tắt.");
        var attempt = tx.execute(s -> attempts.findWithInvoiceByMerchantOrderRef(merchantOrderRef == null ? "" : merchantOrderRef.trim())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy mã giao dịch QR.")));
        try {
            var bodyMap = new LinkedHashMap<String, Object>();
            bodyMap.put("merchantOrderRef", attempt.merchantOrderRef);
            bodyMap.put("amount", attempt.amount);
            bodyMap.put("transactionId", "SIM-" + attempt.merchantOrderRef);
            byte[] rawBody = json.writeValueAsBytes(bodyMap);
            String sig = hmacSha256Hex(rawBody, webhookSecret);
            var res = handleWebhook(rawBody, sig);
            tx.executeWithoutResult(s -> audit.record(actorName, "QR_SANDBOX_SIMULATE", "PAYMENT_ATTEMPT",
                    attempt.merchantOrderRef, "Mô phỏng Webhook QR cho đơn " + PosService.code(attempt.invoice.id)));
            return res;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void verifySignatureOrThrow(byte[] rawBody, String signatureHeader) {
        var unauthorized = new ApiException(HttpStatus.UNAUTHORIZED, "Chữ ký Webhook không hợp lệ.");
        if (rawBody == null || signatureHeader == null || signatureHeader.isBlank()) throw unauthorized;
        String candidate = signatureHeader.trim();
        if (candidate.regionMatches(true, 0, "sha256=", 0, 7)) {
            candidate = candidate.substring(7).trim();
        }
        candidate = candidate.toLowerCase();
        String expected = hmacSha256Hex(rawBody, webhookSecret);
        boolean valid = MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII),
                candidate.getBytes(StandardCharsets.US_ASCII));
        if (!valid) throw unauthorized;
    }

    public static String hmacSha256Hex(byte[] rawBody, String secret) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(rawBody));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
