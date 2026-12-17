package com.supermarket.modules.account;

import com.supermarket.common.ApiException;
import com.supermarket.domain.PasswordOtp;
import com.supermarket.modules.audit.AuditService;
import com.supermarket.repository.*;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tự đặt lại mật khẩu bằng mã OTP 6 số gửi qua email nhân viên.
 * Mã sống 5 phút, mỗi email chỉ xin mã mới sau 60 giây, sai 5 lần thì mã bị khóa.
 */
@Service
public class PasswordOtpService {
    public static final Duration VALIDITY = Duration.ofMinutes(5);
    public static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    public static final int MAX_ATTEMPTS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AccountRepository accounts;
    private final PasswordOtpRepository otps;
    private final ShiftSessionRepository shiftSessions;
    private final PasswordEncoder encoder;
    private final OtpMailer mailer;
    private final AuditService audit;

    public PasswordOtpService(AccountRepository accounts, PasswordOtpRepository otps, ShiftSessionRepository shiftSessions,
                              PasswordEncoder encoder, OtpMailer mailer, AuditService audit) {
        this.accounts = accounts; this.otps = otps; this.shiftSessions = shiftSessions;
        this.encoder = encoder; this.mailer = mailer; this.audit = audit;
    }

    /** Luôn kết thúc bình thường dù email có tồn tại hay không, để không ai dò được danh sách email. */
    @Transactional
    public void send(String email) {
        var now = Instant.now();
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        String hash = encoder.encode(code); // băm cả khi không tìm thấy email để thời gian phản hồi như nhau
        var found = accounts.findByEmployeeEmail(email.trim()).filter(a -> a.enabled);
        if (found.isEmpty()) return;
        var account = found.get();
        var last = otps.findFirstByAccountIdOrderByCreatedAtDesc(account.id);
        if (last.isPresent() && last.get().createdAt.isAfter(now.minus(RESEND_COOLDOWN))) return;
        var otp = new PasswordOtp();
        otp.account = account;
        otp.otpHash = hash;
        otp.createdAt = now;
        otp.expiresAt = now.plus(VALIDITY);
        otps.save(otp);
        String to = account.employee.email;
        String name = account.employee.fullName;
        // Chỉ gửi thư sau khi mã đã lưu thành công.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { mailer.sendOtp(to, name, code, VALIDITY.toMinutes()); }
        });
    }

    /** Lần nhập sai vẫn được lưu (noRollbackFor) để đếm đủ 5 lần. */
    @Transactional(noRollbackFor = ApiException.class)
    public void verify(String email, String code, String newPassword) {
        AccountService.checkPasswordPolicy(newPassword);
        var invalid = ApiException.badRequest("Mã OTP không đúng hoặc đã hết hạn.");
        var account = accounts.findByEmployeeEmail(email.trim()).filter(a -> a.enabled).orElseThrow(() -> invalid);
        var otp = otps.findFirstByAccountIdOrderByCreatedAtDesc(account.id).orElseThrow(() -> invalid);
        var now = Instant.now();
        if (otp.usedAt != null || !otp.expiresAt.isAfter(now)) throw invalid;
        if (otp.attempts >= MAX_ATTEMPTS)
            throw ApiException.badRequest("Mã OTP đã bị khóa do nhập sai " + MAX_ATTEMPTS + " lần. Vui lòng yêu cầu mã mới.");
        if (code == null || !encoder.matches(code, otp.otpHash)) {
            otp.attempts++;
            int left = MAX_ATTEMPTS - otp.attempts;
            throw ApiException.badRequest(left > 0
                    ? "Mã OTP không đúng. Còn " + left + " lần thử."
                    : "Mã OTP đã bị khóa do nhập sai " + MAX_ATTEMPTS + " lần. Vui lòng yêu cầu mã mới.");
        }
        if (encoder.matches(newPassword, account.passwordHash))
            throw ApiException.badRequest("Mật khẩu mới phải khác mật khẩu hiện tại.");
        otp.usedAt = now;
        account.passwordHash = encoder.encode(newPassword); // tăng @Version: mọi JWT cũ hết hiệu lực
        shiftSessions.revokeAllForAccount(account.id);
        audit.record(account.accountName, "PASSWORD_OTP_RESET", "ACCOUNT", account.id,
                "Tự đặt lại mật khẩu bằng mã OTP gửi tới " + account.employee.email);
    }

    @Scheduled(fixedDelay = 3600000) @Transactional
    public void cleanExpired() { otps.deleteExpiredBefore(Instant.now().minus(Duration.ofDays(1))); }
}
