package com.supermarket.service;

import com.supermarket.common.ApiException;
import com.supermarket.domain.*;
import com.supermarket.modules.audit.AuditService;
import com.supermarket.repository.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đăng nhập bằng Bearer JWT 15 phút (giữ trong RAM của SPA) cộng phiên ca 12 giờ trong cookie HttpOnly
 * MC_SHIFT để lấy JWT mới mà không phải nhập lại mật khẩu. Không tạo HttpSession.
 * Khóa màn hình bằng PIN 4 số: sai 5 lần liên tiếp thì thu hồi JWT và mọi phiên ca, buộc đăng nhập lại.
 */
@Service
public class AuthService {
    public static final String SHIFT_COOKIE = "MC_SHIFT";
    public static final String SHIFT_COOKIE_PATH = "/api/auth";
    public static final int MAX_PIN_FAILURES = 5;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AuthenticationManager authentication;
    private final AccountRepository accounts;
    private final RevokedTokenRepository revoked;
    private final ShiftSessionRepository shiftSessions;
    private final WarehouseRepository warehouses;
    private final PosShiftRepository posShifts;
    private final JwtEncoder encoder;
    private final PasswordEncoder passwords;
    private final AuditService audit;
    private final String issuer;
    private final long lifetime;
    private final long shiftLifetime;
    private final boolean cookieSecure;
    private final ConcurrentHashMap<String, Integer> pinFailures = new ConcurrentHashMap<>();
    /** Chống dò mật khẩu: đếm số lần đăng nhập sai theo tên tài khoản (kể cả tên không tồn tại). */
    private record LoginFailures(int count, Instant lockedUntil) {}
    private final ConcurrentHashMap<String, LoginFailures> loginFailures = new ConcurrentHashMap<>();
    private final int maxLoginFailures;
    private final Duration loginLockDuration;

    public AuthService(AuthenticationManager authentication, AccountRepository accounts,
                       RevokedTokenRepository revoked, ShiftSessionRepository shiftSessions,
                       WarehouseRepository warehouses, PosShiftRepository posShifts,
                       JwtEncoder encoder, PasswordEncoder passwords, AuditService audit,
                       @Value("${app.jwt.issuer}") String issuer,
                       @Value("${app.jwt.lifetime-seconds}") long lifetime,
                       @Value("${app.jwt.shift-lifetime-seconds:43200}") long shiftLifetime,
                       @Value("${app.jwt.cookie-secure:false}") boolean cookieSecure,
                       @Value("${app.auth.max-login-failures:5}") int maxLoginFailures,
                       @Value("${app.auth.login-lock-minutes:15}") long loginLockMinutes) {
        this.maxLoginFailures = Math.max(maxLoginFailures, 1);
        this.loginLockDuration = Duration.ofMinutes(Math.max(loginLockMinutes, 1));
        this.authentication = authentication; this.accounts = accounts; this.revoked = revoked;
        this.shiftSessions = shiftSessions; this.warehouses = warehouses; this.posShifts = posShifts;
        this.encoder = encoder; this.passwords = passwords; this.audit = audit;
        this.issuer = issuer; this.lifetime = lifetime; this.shiftLifetime = shiftLifetime;
        this.cookieSecure = cookieSecure;
    }

    public record UserResponse(String accountName, String fullName, List<String> roles, String email,
                               Long warehouseId, String warehouseName, boolean hasPin, int idleLockMinutes) {}
    public record LoginResponse(String accessToken, String tokenType, long expiresIn, UserResponse user) {}
    /** Kết quả đăng nhập: thân JSON trả về và cookie phiên ca đặt qua header Set-Cookie. */
    public record LoginResult(LoginResponse body, ResponseCookie shiftCookie) {}
    public record UnlockResult(boolean unlocked, int remainingAttempts, boolean forceLogout) {}

    @Transactional
    public LoginResult login(String name, String password) {
        String key = name.toLowerCase(java.util.Locale.ROOT);
        var state = loginFailures.get(key);
        var now = Instant.now();
        if (state != null && state.lockedUntil() != null && state.lockedUntil().isAfter(now)) {
            long minutes = Math.max(1, Duration.between(now, state.lockedUntil()).toSeconds() / 60 + 1);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Đăng nhập sai quá " + maxLoginFailures
                    + " lần. Tài khoản tạm khóa đăng nhập, vui lòng thử lại sau " + minutes + " phút.");
        }
        org.springframework.security.core.Authentication verified;
        try {
            verified = authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(name, password));
        } catch (org.springframework.security.core.AuthenticationException e) {
            recordLoginFailure(key, now);
            throw e;
        }
        loginFailures.remove(key);
        var account = accounts.findByAccountName(verified.getName()).orElseThrow(() -> new BadCredentialsException("Invalid credentials"));
        pinFailures.remove(account.accountName);
        return new LoginResult(response(account), openShiftSession(account));
    }

    private void recordLoginFailure(String key, Instant now) {
        if (loginFailures.size() > 10_000) {
            loginFailures.entrySet().removeIf(e -> e.getValue().lockedUntil() == null || e.getValue().lockedUntil().isBefore(now));
        }
        loginFailures.compute(key, (k, old) -> {
            int count = (old == null || (old.lockedUntil() != null && old.lockedUntil().isBefore(now))) ? 1 : old.count() + 1;
            return count >= maxLoginFailures ? new LoginFailures(0, now.plus(loginLockDuration)) : new LoginFailures(count, null);
        });
    }

    /** Đổi cookie MC_SHIFT còn hiệu lực lấy JWT 15 phút mới. */
    @Transactional(readOnly = true)
    public LoginResponse refresh(String cookieValue) {
        var session = validSession(cookieValue);
        return response(session.account);
    }

    @Transactional(readOnly = true)
    public UserResponse me(String name) {
        return user(accounts.findByAccountName(name).orElseThrow(() -> new BadCredentialsException("Invalid credentials")));
    }

    /** Thu hồi JWT hiện tại và phiên ca trong cookie (nếu cookie thuộc cùng tài khoản). */
    @Transactional
    public void logout(Jwt jwt, String cookieValue) {
        revoked.save(new RevokedToken(jwt.getId(), jwt.getExpiresAt()));
        parseCookie(cookieValue).flatMap(parts -> shiftSessions.findWithAccountById(parts[0]))
                .filter(s -> s.account.accountName.equals(jwt.getSubject()))
                .ifPresent(s -> s.revoked = true);
    }

    public ResponseCookie clearedShiftCookie() {
        return ResponseCookie.from(SHIFT_COOKIE, "").httpOnly(true).secure(cookieSecure).sameSite("Strict")
                .path(SHIFT_COOKIE_PATH).maxAge(0).build();
    }

    // ---- PIN khóa màn hình ----

    /** Đặt/đổi PIN 4 số. Cập nhật hàng loạt nên accounts.version giữ nguyên và JWT hiện tại vẫn dùng được. */
    @Transactional
    public void setPin(String accountName, String currentPassword, String pinCode) {
        var account = accounts.findByAccountName(accountName).orElseThrow(() -> ApiException.forbidden("Tài khoản không tồn tại."));
        if (currentPassword == null || !passwords.matches(currentPassword, account.passwordHash))
            throw ApiException.badRequest("Mật khẩu hiện tại không đúng.");
        checkPinFormat(pinCode);
        accounts.updatePinHash(account.id, passwords.encode(pinCode));
        pinFailures.remove(accountName);
        audit.record(accountName, "PIN_SET", "ACCOUNT", account.id, "Đặt mã PIN khóa màn hình cho " + accountName);
    }

    /**
     * Mở khóa màn hình. Nếu tài khoản chưa đặt PIN thì nhận mật khẩu đăng nhập.
     * Sai {@value #MAX_PIN_FAILURES} lần liên tiếp: thu hồi JWT đang dùng và mọi phiên ca của tài khoản.
     */
    @Transactional
    public UnlockResult unlockPin(Jwt jwt, String pinCode) {
        var account = accounts.findByAccountName(jwt.getSubject()).orElseThrow(() -> ApiException.forbidden("Tài khoản không tồn tại."));
        boolean ok = pinCode != null && !pinCode.isEmpty() && pinCode.length() <= 72
                && passwords.matches(pinCode, account.pinHash != null ? account.pinHash : account.passwordHash);
        if (ok) {
            pinFailures.remove(account.accountName);
            return new UnlockResult(true, MAX_PIN_FAILURES, false);
        }
        int failures = pinFailures.merge(account.accountName, 1, Integer::sum);
        if (failures < MAX_PIN_FAILURES) return new UnlockResult(false, MAX_PIN_FAILURES - failures, false);
        pinFailures.remove(account.accountName);
        revoked.save(new RevokedToken(jwt.getId(), jwt.getExpiresAt()));
        shiftSessions.revokeAllForAccount(account.id);
        audit.record(account.accountName, "PIN_LOCKOUT", "ACCOUNT", account.id,
                "Nhập sai PIN " + MAX_PIN_FAILURES + " lần liên tiếp, đã buộc đăng nhập lại");
        return new UnlockResult(false, 0, true);
    }

    public static void checkPinFormat(String pinCode) {
        if (pinCode == null || !pinCode.matches("\\d{4}"))
            throw ApiException.badRequest("Mã PIN phải gồm đúng 4 chữ số.");
    }

    // ---- Dọn dẹp định kỳ ----

    @Scheduled(fixedDelay = 3600000) @Transactional
    public void cleanExpiredRevocations() {
        var now = Instant.now();
        revoked.deleteByExpiresAtBefore(now);
        shiftSessions.deleteExpiredOrRevoked(now);
    }

    // ---- Nội bộ ----

    private LoginResponse response(Account account) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(issuer).subject(account.accountName)
                .issuedAt(now).expiresAt(now.plusSeconds(lifetime)).id(UUID.randomUUID().toString())
                .claim("roles", List.of(account.role.name()))
                .claim("accountVersion", String.valueOf(account.version)).build();
        var token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims));
        return new LoginResponse(token.getTokenValue(), "Bearer", lifetime, user(account));
    }

    private UserResponse user(Account account) {
        var e = account.employee;
        var openShift = posShifts.findFirstByEmployeeIdAndStatusOrderByOpenedAtDesc(e.id, PosShift.Status.OPEN);
        Warehouse assigned = openShift.map(s -> s.warehouse).orElse(e.defaultWarehouse);
        Warehouse policyWh = assigned != null ? assigned
                : warehouses.findFirstByTypeOrderByIdAsc(Warehouse.Type.RETAIL)
                        .or(warehouses::findFirstByOrderByIdAsc).orElse(null);
        return new UserResponse(account.accountName, e.fullName, List.of(account.role.name()), e.email,
                assigned == null ? null : assigned.id,
                assigned == null ? null : assigned.name,
                account.pinHash != null, policyWh == null ? 30 : policyWh.idleLockMinutes);
    }

    private ResponseCookie openShiftSession(Account account) {
        byte[] secretBytes = new byte[32];
        RANDOM.nextBytes(secretBytes);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
        var s = new ShiftSession();
        s.id = UUID.randomUUID().toString();
        s.account = account;
        s.tokenHash = sha256(secret);
        s.accountVersion = account.version;
        s.expiresAt = s.createdAt.plusSeconds(shiftLifetime);
        shiftSessions.save(s);
        return ResponseCookie.from(SHIFT_COOKIE, s.id + "." + secret).httpOnly(true).secure(cookieSecure)
                .sameSite("Strict").path(SHIFT_COOKIE_PATH).maxAge(Duration.ofSeconds(shiftLifetime)).build();
    }

    private ShiftSession validSession(String cookieValue) {
        var expired = new ApiException(HttpStatus.UNAUTHORIZED, "Phiên ca đã hết hạn. Vui lòng đăng nhập lại.");
        var parts = parseCookie(cookieValue).orElseThrow(() -> expired);
        var session = shiftSessions.findWithAccountById(parts[0]).orElseThrow(() -> expired);
        boolean hashOk = MessageDigest.isEqual(session.tokenHash.getBytes(StandardCharsets.US_ASCII),
                sha256(parts[1]).getBytes(StandardCharsets.US_ASCII));
        var account = session.account;
        if (!hashOk || session.revoked || !session.expiresAt.isAfter(Instant.now())
                || !account.enabled || account.version != session.accountVersion) throw expired;
        return session;
    }

    private static java.util.Optional<String[]> parseCookie(String value) {
        if (value == null || value.length() > 200) return java.util.Optional.empty();
        int dot = value.indexOf('.');
        if (dot != 36 || dot == value.length() - 1) return java.util.Optional.empty();
        return java.util.Optional.of(new String[]{value.substring(0, dot), value.substring(dot + 1)});
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
