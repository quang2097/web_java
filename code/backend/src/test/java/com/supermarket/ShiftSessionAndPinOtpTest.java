package com.supermarket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.supermarket.domain.*;
import com.supermarket.repository.*;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Chặng 1: phiên ca 12h (cookie MC_SHIFT), làm mới JWT, PIN khóa màn hình, Email OTP và audit log. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:shift-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "app.jwt.secret=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE="
})
@AutoConfigureMockMvc
class ShiftSessionAndPinOtpTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountRepository accounts;
    @Autowired EmployeeRepository employees;
    @Autowired PasswordRequestRepository passwordRequests;
    @Autowired RevokedTokenRepository revoked;
    @Autowired AuditLogRepository auditLogs;
    @Autowired PasswordEncoder encoder;
    @MockitoBean JavaMailSender mailSender;

    @BeforeEach void seed() {
        passwordRequests.deleteAll();
        revoked.deleteAll();
        accounts.deleteAll(); // shift_sessions và password_otps tự xóa theo (ON DELETE CASCADE)
        employees.deleteAll();
        auditLogs.deleteAll();
        save("admin", "AdminPass123!", "A001", "Quản trị viên", Role.ADMIN, "admin@marketchain.local");
        save("staff", "StaffPass123!", "S001", "Nhân viên thu ngân", Role.STAFF, null);
        save("staff2", "StaffPass456!", "S002", "Thu ngân ca tối", Role.STAFF, "staff2@marketchain.local");
    }

    private void save(String name, String password, String code, String fullName, Role role, String email) {
        var e = new Employee();
        e.employeeCode = code; e.fullName = fullName; e.email = email;
        var a = new Account();
        a.accountName = name; a.passwordHash = encoder.encode(password); a.role = role; a.employee = employees.save(e);
        accounts.save(a);
    }

    private MvcResult login(String name, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("accountName", name, "password", password))))
                .andExpect(status().isOk()).andReturn();
    }

    private String token(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private Cookie shiftCookie(MvcResult r) {
        var c = r.getResponse().getCookie("MC_SHIFT");
        assertNotNull(c, "Đăng nhập phải đặt cookie MC_SHIFT");
        return c;
    }

    private String body(Object... kv) throws Exception {
        var map = new java.util.LinkedHashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) map.put((String) kv[i], kv[i + 1]);
        return json.writeValueAsString(map);
    }

    @Test void loginSetsHttpOnlyShiftCookieAndRefreshIssuesNewTokenUntilLogout() throws Exception {
        var login = login("staff", "StaffPass123!");
        assertNull(login.getRequest().getSession(false), "Không được tạo HttpSession");
        String setCookie = login.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("HttpOnly"), setCookie);
        assertTrue(setCookie.contains("SameSite=Strict"), setCookie);
        assertTrue(setCookie.contains("Path=/api/auth"), setCookie);
        assertTrue(setCookie.contains("Max-Age=43200"), setCookie);
        var cookie = shiftCookie(login);
        String token = token(login);

        // Thiếu header chống CSRF
        mvc.perform(post("/api/auth/refresh").cookie(cookie)).andExpect(status().isForbidden());
        // Thiếu cookie hoặc cookie giả
        mvc.perform(post("/api/auth/refresh").header("X-Requested-With", "MarketChain")).andExpect(status().isUnauthorized());
        var forged = new Cookie("MC_SHIFT", cookie.getValue().substring(0, 37) + "forged-secret");
        mvc.perform(post("/api/auth/refresh").header("X-Requested-With", "MarketChain").cookie(forged))
                .andExpect(status().isUnauthorized());

        var refreshed = mvc.perform(post("/api/auth/refresh").header("X-Requested-With", "MarketChain").cookie(cookie))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.accountName").value("staff"))
                .andExpect(jsonPath("$.user.hasPin").value(false))
                .andExpect(jsonPath("$.user.idleLockMinutes").isNumber()).andReturn();
        String newToken = token(refreshed);
        assertNotEquals(token, newToken);
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + newToken)).andExpect(status().isOk());

        var logout = mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + newToken).cookie(cookie))
                .andExpect(status().isNoContent()).andReturn();
        assertTrue(logout.getResponse().getHeader("Set-Cookie").contains("Max-Age=0"));
        mvc.perform(post("/api/auth/refresh").header("X-Requested-With", "MarketChain").cookie(cookie))
                .andExpect(status().isUnauthorized());
    }

    @Test void passwordChangeAndAccountLockRevokeShiftSession() throws Exception {
        var login = login("staff", "StaffPass123!");
        mvc.perform(post("/api/auth/change-password").header("Authorization", "Bearer " + token(login))
                        .contentType(APPLICATION_JSON)
                        .content(body("currentPassword", "StaffPass123!", "newPassword", "Short1!", "confirmPassword", "Short1!")))
                .andExpect(status().isBadRequest()); // dưới 12 ký tự
        mvc.perform(post("/api/auth/change-password").header("Authorization", "Bearer " + token(login))
                        .contentType(APPLICATION_JSON)
                        .content(body("currentPassword", "StaffPass123!", "newPassword", "NewStaffPass789!", "confirmPassword", "NewStaffPass789!")))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/refresh").header("X-Requested-With", "MarketChain").cookie(shiftCookie(login)))
                .andExpect(status().isUnauthorized());

        var second = login("staff", "NewStaffPass789!");
        String admin = token(login("admin", "AdminPass123!"));
        long staffId = accounts.findByAccountName("staff").orElseThrow().id;
        mvc.perform(put("/api/management/accounts/" + staffId + "/enabled").header("Authorization", "Bearer " + admin)
                .contentType(APPLICATION_JSON).content(body("enabled", false))).andExpect(status().isOk());
        mvc.perform(post("/api/auth/refresh").header("X-Requested-With", "MarketChain").cookie(shiftCookie(second)))
                .andExpect(status().isUnauthorized());
    }

    @Test void pinSetUnlockKeepsTokenValidAndFiveFailuresForceLogout() throws Exception {
        var login = login("staff", "StaffPass123!");
        String token = token(login);
        var cookie = shiftCookie(login);

        // Chưa đặt PIN: mở khóa bằng mật khẩu đăng nhập
        mvc.perform(post("/api/auth/unlock-pin").header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content(body("pinCode", "StaffPass123!"))).andExpect(status().isOk());

        mvc.perform(put("/api/auth/pin").header("Authorization", "Bearer " + token).contentType(APPLICATION_JSON)
                .content(body("currentPassword", "WrongPass123!", "pinCode", "2468"))).andExpect(status().isBadRequest());
        mvc.perform(put("/api/auth/pin").header("Authorization", "Bearer " + token).contentType(APPLICATION_JSON)
                .content(body("currentPassword", "StaffPass123!", "pinCode", "24a8"))).andExpect(status().isBadRequest());
        mvc.perform(put("/api/auth/pin").header("Authorization", "Bearer " + token).contentType(APPLICATION_JSON)
                .content(body("currentPassword", "StaffPass123!", "pinCode", "2468"))).andExpect(status().isNoContent());

        // Đặt PIN không làm hỏng JWT và phiên ca đang dùng
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hasPin").value(true));
        mvc.perform(post("/api/auth/refresh").header("X-Requested-With", "MarketChain").cookie(cookie))
                .andExpect(status().isOk());

        mvc.perform(post("/api/auth/unlock-pin").header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON).content(body("pinCode", "1111")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.remainingAttempts").value(4));
        mvc.perform(post("/api/auth/unlock-pin").header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content(body("pinCode", "2468"))).andExpect(status().isOk());

        for (int i = 1; i <= 4; i++) {
            mvc.perform(post("/api/auth/unlock-pin").header("Authorization", "Bearer " + token)
                            .contentType(APPLICATION_JSON).content(body("pinCode", "0000")))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.forceLogout").value(false));
        }
        mvc.perform(post("/api/auth/unlock-pin").header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON).content(body("pinCode", "0000")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.forceLogout").value(true));
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").header("X-Requested-With", "MarketChain").cookie(cookie))
                .andExpect(status().isUnauthorized());
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> a.actionType.equals("PIN_LOCKOUT")));
    }

    @Test void emailOtpResetsPasswordOnceAndAuditsIt() throws Exception {
        String admin = token(login("admin", "AdminPass123!"));
        long staffId = accounts.findByAccountName("staff").orElseThrow().id;
        mvc.perform(put("/api/management/accounts/" + staffId + "/profile").header("Authorization", "Bearer " + admin)
                        .contentType(APPLICATION_JSON).content(body("email", "Staff@MarketChain.local")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("staff@marketchain.local"));
        // Email đã thuộc người khác
        mvc.perform(put("/api/management/accounts/" + staffId + "/profile").header("Authorization", "Bearer " + admin)
                .contentType(APPLICATION_JSON).content(body("email", "staff2@marketchain.local"))).andExpect(status().isConflict());
        mvc.perform(put("/api/management/accounts/" + staffId + "/profile").header("Authorization", "Bearer " + admin)
                .contentType(APPLICATION_JSON).content(body("email", "staff@marketchain.local"))).andExpect(status().isOk());

        // Email lạ: vẫn 202, không gửi thư
        mvc.perform(post("/api/auth/password-otp/send").contentType(APPLICATION_JSON).content(body("email", "nobody@example.com")))
                .andExpect(status().isAccepted());
        mvc.perform(post("/api/auth/password-otp/send").contentType(APPLICATION_JSON).content(body("email", "staff@marketchain.local")))
                .andExpect(status().isAccepted());
        // Gửi lại ngay trong 60 giây: không sinh mã mới
        mvc.perform(post("/api/auth/password-otp/send").contentType(APPLICATION_JSON).content(body("email", "staff@marketchain.local")))
                .andExpect(status().isAccepted());
        String code = captureOtp("staff@marketchain.local");
        Thread.sleep(300);
        verify(mailSender, times(1)).send(any(SimpleMailMessage.class));

        String wrong = code.equals("000000") ? "111111" : "000000";
        mvc.perform(post("/api/auth/password-otp/verify").contentType(APPLICATION_JSON)
                .content(body("email", "staff@marketchain.local", "otp", wrong, "newPassword", "OtpResetPass2026!")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/password-otp/verify").contentType(APPLICATION_JSON)
                .content(body("email", "staff@marketchain.local", "otp", code, "newPassword", "short")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/password-otp/verify").contentType(APPLICATION_JSON)
                .content(body("email", "staff@marketchain.local", "otp", code, "newPassword", "OtpResetPass2026!")))
                .andExpect(status().isNoContent());
        // Mã chỉ dùng một lần
        mvc.perform(post("/api/auth/password-otp/verify").contentType(APPLICATION_JSON)
                .content(body("email", "staff@marketchain.local", "otp", code, "newPassword", "AnotherPass2026!")))
                .andExpect(status().isBadRequest());

        login("staff", "OtpResetPass2026!");
        mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON)
                .content(body("accountName", "staff", "password", "StaffPass123!"))).andExpect(status().isUnauthorized());
        assertTrue(auditLogs.findAll().stream().anyMatch(a -> a.actionType.equals("PASSWORD_OTP_RESET") && a.actorAccount.equals("staff")));
    }

    @Test void otpIsLockedAfterFiveWrongAttempts() throws Exception {
        mvc.perform(post("/api/auth/password-otp/send").contentType(APPLICATION_JSON).content(body("email", "staff2@marketchain.local")))
                .andExpect(status().isAccepted());
        String code = captureOtp("staff2@marketchain.local");
        String wrong = code.equals("999999") ? "888888" : "999999";
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/auth/password-otp/verify").contentType(APPLICATION_JSON)
                    .content(body("email", "staff2@marketchain.local", "otp", wrong, "newPassword", "LockedOutPass2026!")))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/auth/password-otp/verify").contentType(APPLICATION_JSON)
                        .content(body("email", "staff2@marketchain.local", "otp", code, "newPassword", "LockedOutPass2026!")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("khóa")));
        login("staff2", "StaffPass456!");
    }

    @Test void auditLogsAreAdminOnlyAndRecordAccountActions() throws Exception {
        String admin = token(login("admin", "AdminPass123!"));
        String staff = token(login("staff", "StaffPass123!"));
        mvc.perform(post("/api/management/accounts").header("Authorization", "Bearer " + admin).contentType(APPLICATION_JSON)
                        .content(body("accountName", "staff3", "password", "Staff3Pass2026!", "fullName", "Thu ngân 3",
                                "employeeCode", "S003", "role", "STAFF", "email", "staff3@marketchain.local", "pinCode", "1357")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hasPin").value(true))
                .andExpect(jsonPath("$.email").value("staff3@marketchain.local"));
        mvc.perform(post("/api/management/accounts").header("Authorization", "Bearer " + admin).contentType(APPLICATION_JSON)
                        .content(body("accountName", "staff4", "password", "Short123!", "fullName", "Thu ngân 4",
                                "employeeCode", "S004", "role", "STAFF")))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/admin/audit-logs").header("Authorization", "Bearer " + staff)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/audit-logs").param("action", "account_create").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].actorAccount").value("admin"))
                .andExpect(jsonPath("$.items[0].summary").value(org.hamcrest.Matchers.containsString("staff3")));
    }

    private String captureOtp(String email) {
        var captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, timeout(5000).atLeastOnce()).send(captor.capture());
        var msg = captor.getAllValues().stream().filter(m -> m.getTo() != null && m.getTo()[0].equals(email))
                .reduce((a, b) -> b).orElseThrow();
        var m = Pattern.compile("(\\d{6})").matcher(msg.getText());
        assertTrue(m.find(), "Email phải chứa mã 6 số");
        return m.group(1);
    }
}
