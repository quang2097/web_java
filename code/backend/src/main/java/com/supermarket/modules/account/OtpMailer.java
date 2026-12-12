package com.supermarket.modules.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Gửi mã OTP qua SMTP ở luồng nền để API trả về ngay (không lộ email nào tồn tại qua thời gian phản hồi).
 * Không có SMTP (chưa bật MailHog) thì chỉ ghi cảnh báo; bật MAIL_DEV_LOG_OTP=true để in mã ra log khi chạy thử.
 */
@Component
public class OtpMailer {
    private static final Logger log = LoggerFactory.getLogger(OtpMailer.class);
    private final ObjectProvider<JavaMailSender> mailSender;
    private final String from;
    private final boolean devLogOtp;

    public OtpMailer(ObjectProvider<JavaMailSender> mailSender,
                     @Value("${app.mail.from:no-reply@marketchain.local}") String from,
                     @Value("${app.mail.dev-log-otp:false}") boolean devLogOtp) {
        this.mailSender = mailSender; this.from = from; this.devLogOtp = devLogOtp;
    }

    @Async
    public void sendOtp(String email, String fullName, String code, long validMinutes) {
        var sender = mailSender.getIfAvailable();
        try {
            if (sender == null) throw new IllegalStateException("Chưa cấu hình spring.mail.host");
            var message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(email);
            message.setSubject("Market Chain: mã đặt lại mật khẩu " + code);
            message.setText("Xin chào " + fullName + ",\n\n"
                    + "Mã đặt lại mật khẩu của bạn là: " + code + "\n"
                    + "Mã có hiệu lực trong " + validMinutes + " phút và chỉ dùng được một lần.\n\n"
                    + "Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này và báo cho Quản lý cửa hàng.\n");
            sender.send(message);
        } catch (Exception e) {
            log.warn("Không gửi được email OTP tới {}: {}", email, e.getMessage());
            if (devLogOtp) log.warn("[DEV] Mã OTP cho {}: {}", email, code);
        }
    }
}
