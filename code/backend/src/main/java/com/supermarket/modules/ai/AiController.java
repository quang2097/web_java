package com.supermarket.modules.ai;

import com.supermarket.domain.ReceiptIngestion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class AiController {
    private final AiService service;
    private final ReceiptIngestionService ingestions;
    private final SseHub sseHub;

    public AiController(AiService service, ReceiptIngestionService ingestions, SseHub sseHub) {
        this.service = service;
        this.ingestions = ingestions;
        this.sseHub = sseHub;
    }

    public record ChatRequest(
            @NotBlank @Size(max = 1000) String question,
            List<CloudAiClient.ChatTurn> history) {}

    @GetMapping("/api/pos/ai/status")
    public AiService.AiStatus status() { return service.status(); }

    /** Thu ngân gửi ảnh chụp sản phẩm để nhận diện khi không quét được mã vạch (lọc đúng tồn kệ chi nhánh). */
    @PostMapping("/api/pos/ai/recognize-product")
    public AiService.RecognitionResult recognize(
            @RequestParam("image") MultipartFile image,
            @RequestParam(required = false) Long warehouseId) {
        return service.recognizeProduct(image, warehouseId);
    }

    /** Quản lý hỏi trợ lý về doanh thu, tồn kho, dự báo nhập hàng và gợi ý điều chuyển chi nhánh. */
    @PostMapping("/api/management/ai/chat")
    public AiService.ChatAnswer chat(@Valid @RequestBody ChatRequest r) {
        return service.ask(r.question(), r.history());
    }

    // ---- Luồng SSE thời gian thực (vé sseTicket dùng 1 lần, sống 30 giây - TDD 3.1 & 4.3) ----

    @PostMapping("/api/management/events/ticket")
    public SseHub.TicketResponse issueSseTicket(@AuthenticationPrincipal Jwt jwt) {
        return sseHub.issueTicket(jwt.getSubject());
    }

    @GetMapping(value = "/api/management/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvents(@RequestParam(required = false) String ticket) {
        return sseHub.subscribe(ticket);
    }

    // ---- Nhập kho AI không chạm (Zero-Touch Receipt Ingestion - TDD 4.3 & 5.4) ----

    @GetMapping("/api/management/receipt-ingestions")
    public List<ReceiptIngestionService.IngestionView> listIngestions(
            @RequestParam(required = false) ReceiptIngestion.Status status) {
        return ingestions.list(status);
    }

    @GetMapping("/api/management/receipt-ingestions/{id}")
    public ReceiptIngestionService.IngestionView getIngestion(@PathVariable long id) {
        return ingestions.get(id);
    }

    @PostMapping("/api/management/receipt-ingestions/upload")
    public ReceiptIngestionService.IngestResult uploadReceipt(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam("image") MultipartFile image,
            @RequestParam(required = false) Long warehouseId) {
        return ingestions.upload(jwt.getSubject(), image, warehouseId);
    }

    @PostMapping("/api/management/receipt-ingestions/{id}/approve")
    public ReceiptIngestionService.IngestionView approveIngestion(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable long id,
            @RequestBody(required = false) ReceiptIngestionService.ApproveInput body) {
        return ingestions.approve(jwt.getSubject(), id, body);
    }

    @PostMapping("/api/management/receipt-ingestions/{id}/reject")
    public ReceiptIngestionService.IngestionView rejectIngestion(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable long id) {
        return ingestions.reject(jwt.getSubject(), id);
    }
}
