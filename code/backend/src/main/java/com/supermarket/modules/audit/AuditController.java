package com.supermarket.modules.audit;

import org.springframework.web.bind.annotation.*;

/** Tra cứu lịch sử thao tác. Chỉ ADMIN (chặn ở SecurityConfig: /api/admin/**). */
@RestController
public class AuditController {
    private final AuditService service;
    public AuditController(AuditService service) { this.service = service; }

    @GetMapping("/api/admin/audit-logs")
    public AuditService.AuditPage search(@RequestParam(required = false) String actor,
                                         @RequestParam(required = false) String action,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "50") int size) {
        return service.search(actor, action, page, size);
    }
}
