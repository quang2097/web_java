package com.supermarket.modules.report;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class ReportController {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final ReportService service;
    public ReportController(ReportService service) { this.service = service; }

    @GetMapping("/api/management/reports/summary")
    public ReportService.Summary summary(@RequestParam(defaultValue = "14") int days,
                                         @RequestParam(required = false) Long warehouseId) {
        return service.summary(days, warehouseId);
    }

    @GetMapping("/api/management/reports/forecast")
    public List<ReportService.ForecastRow> forecast(@RequestParam(required = false) Long warehouseId) {
        return service.forecast(warehouseId);
    }

    @GetMapping("/api/management/reports/transfer-suggestions")
    public List<ReportService.TransferSuggestion> transferSuggestions() {
        return service.transferSuggestions();
    }

    @GetMapping("/api/management/reports/export.csv")
    public ResponseEntity<byte[]> exportCsv(@RequestParam(defaultValue = "14") int days,
                                            @RequestParam(required = false) Long warehouseId) {
        byte[] csv = service.exportCsv(days, warehouseId);
        String filename = "marketchain-report-" + LocalDate.now(ZONE) + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .body(csv);
    }

    @GetMapping("/api/pos/recommendations")
    public List<ReportService.TopProduct> recommendations(@RequestParam List<Long> skuIds) {
        return service.boughtTogether(skuIds);
    }
}