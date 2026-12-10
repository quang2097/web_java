package com.supermarket.modules.account;

import com.supermarket.common.ApiException;
import com.supermarket.domain.*;
import com.supermarket.modules.audit.AuditService;
import com.supermarket.repository.*;
import com.supermarket.service.AuthService;
import java.time.Instant;
import java.util.List;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ca sử dụng: Đổi mật khẩu, Quên mật khẩu / Tạo yêu cầu đổi mật khẩu, Xử lý yêu cầu đổi mật khẩu, Tạo tài khoản.
 * Quy tắc phân quyền: ADMIN quản lý mọi tài khoản; MANAGER chỉ quản lý tài khoản STAFF.
 * Mỗi lần đổi mật khẩu/khoá tài khoản, @Version của Account tăng nên mọi JWT cũ đều bị từ chối;
 * phiên ca 12h (cookie MC_SHIFT) của tài khoản đó cũng bị thu hồi. Mọi thao tác đều ghi audit_logs.
 */
@Service
public class AccountService {
    private final AccountRepository accounts;
    private final EmployeeRepository employees;
    private final PasswordRequestRepository requests;
    private final PasswordEncoder encoder;
    private final WarehouseRepository warehouses;
    private final ShiftSessionRepository shiftSessions;
    private final AuditService audit;

    public AccountService(AccountRepository accounts, EmployeeRepository employees,
                          PasswordRequestRepository requests, PasswordEncoder encoder,
                          WarehouseRepository warehouses, ShiftSessionRepository shiftSessions, AuditService audit) {
        this.accounts = accounts; this.employees = employees; this.requests = requests; this.encoder = encoder;
        this.warehouses = warehouses; this.shiftSessions = shiftSessions; this.audit = audit;
    }

    public record AccountView(Long id, String accountName, String fullName, String employeeCode, Role role, boolean enabled,
                              String email, Long warehouseId, String warehouseName, boolean hasPin) {
        static AccountView of(Account a) {
            var e = a.employee;
            var w = e.defaultWarehouse;
            return new AccountView(a.id, a.accountName, e.fullName, e.employeeCode, a.role, a.enabled,
                    e.email, w == null ? null : w.id, w == null ? null : w.name, a.pinHash != null);
        }
    }
    public record RequestView(Long id, String accountName, Role role, String fullName, String employeeCode, String reason,
                              PasswordRequest.Status status, String handledBy, Instant createdAt, Instant handledAt) {
        static RequestView of(PasswordRequest r) {
            return new RequestView(r.id, r.account.accountName, r.account.role, r.fullName, r.employeeCode, r.reason, r.status,
                    r.handledBy == null ? null : r.handledBy.accountName, r.createdAt, r.handledAt);
        }
    }

    public static final int MIN_PASSWORD = 12;
    public static final int MAX_PASSWORD = 72; // giới hạn của BCrypt

    static void checkPasswordPolicy(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD
                || password.chars().anyMatch(c -> c < 32 || c > 126))
            throw ApiException.badRequest("Mật khẩu mới phải dài " + MIN_PASSWORD + " đến " + MAX_PASSWORD
                    + " ký tự, chỉ gồm chữ không dấu, số và ký tự đặc biệt.");
    }

    private String normalizeEmail(String email, Long currentEmployeeId) {
        if (email == null || email.isBlank()) return null;
        var value = email.trim().toLowerCase();
        if (value.length() > 160 || !value.matches("[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}"))
            throw ApiException.badRequest("Email không hợp lệ.");
        var owner = accounts.findByEmployeeEmail(value);
        if (owner.isPresent() && !owner.get().employee.id.equals(currentEmployeeId))
            throw ApiException.conflict("Email đã được dùng cho nhân viên khác.");
        if (owner.isEmpty() && currentEmployeeId == null && employees.existsByEmailIgnoreCase(value))
            throw ApiException.conflict("Email đã được dùng cho nhân viên khác.");
        return value;
    }

    private Warehouse warehouse(Long id) {
        return id == null ? null : warehouses.findById(id).orElseThrow(() -> ApiException.badRequest("Kho/cửa hàng không hợp lệ."));
    }

    private Account current(String accountName) {
        return accounts.findByAccountName(accountName).orElseThrow(() -> ApiException.forbidden("Tài khoản không tồn tại."));
    }

    private static boolean canManage(Account actor, Role target) {
        return actor.role == Role.ADMIN || (actor.role == Role.MANAGER && target == Role.STAFF);
    }

    // ---- Đổi mật khẩu (người dùng đã đăng nhập) ----
    @Transactional
    public void changePassword(String accountName, String currentPassword, String newPassword, String confirmPassword) {
        var account = current(accountName);
        if (!encoder.matches(currentPassword, account.passwordHash))
            throw ApiException.badRequest("Mật khẩu hiện tại không đúng.");
        if (!newPassword.equals(confirmPassword))
            throw ApiException.badRequest("Xác nhận mật khẩu mới không khớp.");
        if (newPassword.equals(currentPassword))
            throw ApiException.badRequest("Mật khẩu mới phải khác mật khẩu hiện tại.");
        checkPasswordPolicy(newPassword);
        account.passwordHash = encoder.encode(newPassword);
        shiftSessions.revokeAllForAccount(account.id);
        audit.record(accountName, "PASSWORD_CHANGE", "ACCOUNT", account.id, "Tự đổi mật khẩu");
    }

    // ---- Quên mật khẩu: gửi thông tin cá nhân để tạo yêu cầu (không cần đăng nhập) ----
    @Transactional
    public void createPasswordRequest(String accountName, String fullName, String employeeCode, String reason) {
        // Luôn trả về cùng một phản hồi để không lộ tài khoản nào tồn tại.
        accounts.findByAccountName(accountName.trim())
                .filter(a -> a.employee.fullName.trim().equalsIgnoreCase(fullName.trim())
                        && a.employee.employeeCode.trim().equalsIgnoreCase(employeeCode.trim()))
                .filter(a -> !requests.existsByAccountIdAndStatus(a.id, PasswordRequest.Status.PENDING))
                .ifPresent(a -> {
                    var r = new PasswordRequest();
                    r.account = a; r.fullName = fullName.trim(); r.employeeCode = employeeCode.trim();
                    r.reason = reason == null || reason.isBlank() ? null : reason.trim();
                    requests.save(r);
                });
    }

    // ---- Xử lý yêu cầu đổi mật khẩu (Quản lý: nhân viên; Admin: tất cả) ----
    @Transactional(readOnly = true)
    public List<RequestView> listRequests(String actorName) {
        var actor = current(actorName);
        return requests.findAllForReview().stream()
                .filter(r -> canManage(actor, r.account.role))
                .map(RequestView::of).toList();
    }

    @Transactional
    public RequestView handleRequest(String actorName, long id, boolean approve, String newPassword) {
        var actor = current(actorName);
        var r = requests.findWithDetailsById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu."));
        if (!canManage(actor, r.account.role)) throw ApiException.forbidden("Bạn không có quyền xử lý yêu cầu này.");
        if (r.status != PasswordRequest.Status.PENDING) throw ApiException.conflict("Yêu cầu đã được xử lý trước đó.");
        if (approve) {
            checkPasswordPolicy(newPassword);
            r.account.passwordHash = encoder.encode(newPassword);
            accounts.save(r.account);
            shiftSessions.revokeAllForAccount(r.account.id);
        }
        r.status = approve ? PasswordRequest.Status.APPROVED : PasswordRequest.Status.REJECTED;
        r.handledBy = actor;
        r.handledAt = Instant.now();
        audit.record(actorName, approve ? "PASSWORD_RESET_APPROVE" : "PASSWORD_RESET_REJECT", "ACCOUNT", r.account.id,
                (approve ? "Cấp lại mật khẩu cho " : "Từ chối yêu cầu đổi mật khẩu của ") + r.account.accountName);
        return RequestView.of(r);
    }

    // ---- Tạo / quản lý tài khoản ----
    @Transactional(readOnly = true)
    public List<AccountView> listAccounts(String actorName) {
        var actor = current(actorName);
        return accounts.findAllByOrderByIdAsc().stream()
                .filter(a -> canManage(actor, a.role) || a.id.equals(actor.id))
                .map(AccountView::of).toList();
    }

    @Transactional
    public AccountView createAccount(String actorName, String accountName, String password, String fullName,
                                     String employeeCode, Role role) {
        return createAccount(actorName, accountName, password, fullName, employeeCode, role, null, null, null);
    }

    @Transactional
    public AccountView createAccount(String actorName, String accountName, String password, String fullName,
                                     String employeeCode, Role role, String email, Long warehouseId, String pinCode) {
        var actor = current(actorName);
        if (!canManage(actor, role))
            throw ApiException.forbidden(actor.role == Role.MANAGER
                    ? "Quản lý chỉ được tạo tài khoản nhân viên." : "Bạn không có quyền tạo tài khoản này.");
        if (accounts.findByAccountName(accountName).isPresent()) throw ApiException.conflict("Tên tài khoản đã tồn tại.");
        if (employees.existsByEmployeeCode(employeeCode.trim())) throw ApiException.conflict("Mã nhân viên đã tồn tại.");
        checkPasswordPolicy(password);
        if (pinCode != null && !pinCode.isBlank()) AuthService.checkPinFormat(pinCode);
        var employee = new Employee();
        employee.employeeCode = employeeCode.trim();
        employee.fullName = fullName.trim();
        employee.email = normalizeEmail(email, null);
        employee.defaultWarehouse = warehouse(warehouseId);
        var account = new Account();
        account.accountName = accountName;
        account.passwordHash = encoder.encode(password);
        account.role = role;
        account.pinHash = pinCode == null || pinCode.isBlank() ? null : encoder.encode(pinCode);
        account.employee = employees.save(employee);
        var saved = accounts.save(account);
        audit.record(actorName, "ACCOUNT_CREATE", "ACCOUNT", saved.id,
                "Tạo tài khoản " + accountName + " (" + role + ", mã NV " + employee.employeeCode + ")");
        return AccountView.of(saved);
    }

    /** Cập nhật email nhận OTP và kho trực thuộc. Không đổi accounts.version nên JWT của nhân viên vẫn dùng được. */
    @Transactional
    public AccountView updateProfile(String actorName, long id, String email, Long warehouseId) {
        var actor = current(actorName);
        var account = accounts.findWithEmployeeById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy tài khoản."));
        if (!canManage(actor, account.role)) throw ApiException.forbidden("Bạn không có quyền thay đổi tài khoản này.");
        var employee = account.employee;
        employee.email = normalizeEmail(email, employee.id);
        employee.defaultWarehouse = warehouse(warehouseId);
        audit.record(actorName, "ACCOUNT_PROFILE_UPDATE", "ACCOUNT", account.id,
                "Cập nhật email/kho trực thuộc của " + account.accountName
                        + (employee.defaultWarehouse == null ? "" : " (kho " + employee.defaultWarehouse.code + ")"));
        return AccountView.of(account);
    }

    @Transactional
    public AccountView setEnabled(String actorName, long id, boolean enabled) {
        var actor = current(actorName);
        var account = accounts.findWithEmployeeById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy tài khoản."));
        if (account.id.equals(actor.id)) throw ApiException.badRequest("Bạn không thể tự khoá tài khoản của mình.");
        if (!canManage(actor, account.role)) throw ApiException.forbidden("Bạn không có quyền thay đổi tài khoản này.");
        account.enabled = enabled;
        accounts.saveAndFlush(account);
        if (!enabled) shiftSessions.revokeAllForAccount(account.id);
        audit.record(actorName, enabled ? "ACCOUNT_ENABLE" : "ACCOUNT_DISABLE", "ACCOUNT", account.id,
                (enabled ? "Mở khóa tài khoản " : "Khóa tài khoản ") + account.accountName);
        return AccountView.of(account);
    }
}