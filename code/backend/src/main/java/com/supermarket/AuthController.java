package com.supermarket;

import com.supermarket.service.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    /** Header bắt buộc cho /refresh: form cross-site không đặt được header tùy chỉnh nên chặn được CSRF. */
    public static final String CSRF_HEADER = "X-Requested-With";
    public static final String CSRF_HEADER_VALUE = "MarketChain";

    private final AuthService auth;
    public AuthController(AuthService auth) { this.auth = auth; }

    public record LoginRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_.-]{3,64}") String accountName,
            @NotBlank @Size(max = 72) @Pattern(regexp = "[\\x20-\\x7E]+") String password) {}
    public record PinRequest(@NotBlank @Size(max = 72) String currentPassword,
                             @NotBlank @Pattern(regexp = "\\d{4}") String pinCode) {}
    public record UnlockRequest(@NotBlank @Size(max = 72) String pinCode) {}

    /** Trả JWT 15 phút trong thân JSON và đặt cookie HttpOnly MC_SHIFT (phiên ca 12 giờ). Không tạo HttpSession. */
    @PostMapping("/login")
    public ResponseEntity<AuthService.LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        var result = auth.login(request.accountName(), request.password());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, result.shiftCookie().toString()).body(result.body());
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@RequestHeader(value = CSRF_HEADER, required = false) String requestedWith,
                                     @CookieValue(value = AuthService.SHIFT_COOKIE, required = false) String shiftCookie) {
        if (!CSRF_HEADER_VALUE.equals(requestedWith))
            return ResponseEntity.status(403).body(Map.of("message", "Thiếu header " + CSRF_HEADER + "."));
        return ResponseEntity.ok(auth.refresh(shiftCookie));
    }

    @GetMapping("/me")
    public AuthService.UserResponse me(@AuthenticationPrincipal Jwt jwt) { return auth.me(jwt.getSubject()); }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt,
                                       @CookieValue(value = AuthService.SHIFT_COOKIE, required = false) String shiftCookie) {
        auth.logout(jwt, shiftCookie);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, auth.clearedShiftCookie().toString()).build();
    }

    @PutMapping("/pin")
    public ResponseEntity<Void> setPin(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PinRequest request) {
        auth.setPin(jwt.getSubject(), request.currentPassword(), request.pinCode());
        return ResponseEntity.noContent().build();
    }

    /** 200 khi đúng PIN; 401 khi sai, kèm số lần còn lại. forceLogout=true nghĩa là JWT và phiên ca đã bị thu hồi. */
    @PostMapping("/unlock-pin")
    public ResponseEntity<Map<String, Object>> unlockPin(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UnlockRequest request) {
        var result = auth.unlockPin(jwt, request.pinCode());
        if (result.unlocked()) return ResponseEntity.ok(Map.of("unlocked", true));
        var builder = ResponseEntity.status(401);
        if (result.forceLogout()) builder.header(HttpHeaders.SET_COOKIE, auth.clearedShiftCookie().toString());
        return builder.body(Map.of(
                "message", result.forceLogout()
                        ? "Nhập sai mã PIN quá " + AuthService.MAX_PIN_FAILURES + " lần. Vui lòng đăng nhập lại."
                        : "Mã PIN không đúng. Còn " + result.remainingAttempts() + " lần thử.",
                "remainingAttempts", result.remainingAttempts(),
                "forceLogout", result.forceLogout()));
    }
}
