package com.supermarket.modules.audit;

import com.supermarket.domain.AuditLog;
import com.supermarket.repository.AuditLogRepository;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ghi lịch sử thao tác nhạy cảm (đổi giá, nhập kho, tạo/khóa tài khoản, đặt lại mật khẩu, PIN...).
 * Chạy trong giao dịch của nghiệp vụ gọi tới: nghiệp vụ rollback thì log cũng không được ghi.
 */
@Service
public class AuditService {
    public static final String SYSTEM = "system";
    private final AuditLogRepository logs;

    public AuditService(AuditLogRepository logs) { this.logs = logs; }

    public record AuditView(Long id, String actorAccount, String actionType, String targetType, String targetRef,
                            String summary, Instant createdAt) {
        static AuditView of(AuditLog a) {
            return new AuditView(a.id, a.actorAccount, a.actionType, a.targetType, a.targetRef, a.summary, a.createdAt);
        }
    }
    public record AuditPage(List<AuditView> items, int page, int size, long totalElements, int totalPages) {}

    /** Ghi log với người thực hiện lấy từ JWT của request hiện tại ("system" nếu chạy nền). */
    @Transactional
    public void record(String actionType, String targetType, Object targetRef, String summary) {
        record(currentActor(), actionType, targetType, targetRef, summary);
    }

    @Transactional
    public void record(String actor, String actionType, String targetType, Object targetRef, String summary) {
        var a = new AuditLog();
        a.actorAccount = truncate(actor == null || actor.isBlank() ? SYSTEM : actor, 64);
        a.actionType = truncate(actionType, 40);
        a.targetType = truncate(targetType, 40);
        a.targetRef = targetRef == null ? null : truncate(String.valueOf(targetRef), 100);
        a.summary = truncate(summary == null || summary.isBlank() ? actionType : summary, 1000);
        logs.save(a);
    }

    @Transactional(readOnly = true)
    public AuditPage search(String actor, String action, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 200);
        var result = logs.search(actor == null ? "" : actor.trim(), action == null ? "" : action.trim().toUpperCase(),
                PageRequest.of(p, s));
        return new AuditPage(result.getContent().stream().map(AuditView::of).toList(), p, s,
                result.getTotalElements(), result.getTotalPages());
    }

    public static String currentActor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth instanceof AnonymousAuthenticationToken || auth.getName() == null) return SYSTEM;
        return auth.getName();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
