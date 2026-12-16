// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.notification.infrastructure.mail;

import com.nexaticket.notification.domain.port.EmailSender;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Gửi qua SMTP. Ở dev là Mailpit, ở production là nhà cung cấp thật.
 *
 * <p>Mọi lỗi được bọc thành {@link SendFailedException} để tầng application xử lý đồng nhất: nó
 * không cần biết lỗi đến từ mạng, từ xác thực hay từ địa chỉ sai — cả ba đều dẫn tới "thử lại rồi
 * bỏ cuộc sau năm lần".
 *
 * <p><b>Danh sách miền được nhận thư</b> ({@code MAIL_ALLOWED_DOMAINS}, ví dụ {@code gmail.com}):
 * hệ thống có hàng trăm tài khoản giả lập ({@code @example.com}) dùng cho demo. Thư gửi tới chúng
 * không tới được ai mà vẫn bị nhà cung cấp SMTP tính là thư trả về, làm giảm uy tín hộp thư gửi đi.
 * Miền không nằm trong danh sách thì bỏ qua (coi như đã xử lý, không thử lại) và chỉ ghi log tên
 * miền. Bỏ trống thì gửi mọi nơi — đúng cho dev với Mailpit.
 */
@Component
public class SmtpEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);

    private final JavaMailSender mailSender;
    private final String from;
    private final Set<String> allowedDomains;

    public SmtpEmailSender(JavaMailSender mailSender, String from) {
        this(mailSender, from, "");
    }

    @Autowired
    public SmtpEmailSender(
            JavaMailSender mailSender,
            @Value("${nexaticket.notification.from:no-reply@nexaticket.vn}") String from,
            @Value("${nexaticket.notification.allowed-recipient-domains:}") String allowedDomains) {
        this.mailSender = mailSender;
        this.from = from;
        this.allowedDomains = Arrays.stream(allowedDomains.split(","))
                .map(d -> d.trim().toLowerCase(Locale.ROOT))
                .filter(d -> !d.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** {@code true} nếu được phép gửi tới địa chỉ này theo danh sách miền. */
    boolean deliverable(String recipient) {
        if (allowedDomains.isEmpty()) {
            return true;
        }
        int at = recipient == null ? -1 : recipient.lastIndexOf('@');
        return at >= 0
                && allowedDomains.contains(recipient.substring(at + 1).trim().toLowerCase(Locale.ROOT));
    }

    @Override
    public void send(String recipient, String subject, String body) {
        if (!deliverable(recipient)) {
            int at = recipient == null ? -1 : recipient.lastIndexOf('@');
            // Chỉ ghi tên miền, không ghi địa chỉ: log không phải chỗ chứa dữ liệu cá nhân.
            log.info("Bỏ qua thư tới miền không được phép: {}", at >= 0 ? recipient.substring(at + 1) : "(không có @)");
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject(subject);
        message.setText(body);
        try {
            mailSender.send(message);
            // KHÔNG log địa chỉ email: log của hệ thống không phải chỗ chứa dữ liệu cá nhân.
            log.debug("Đã gửi thư: {}", subject);
        } catch (RuntimeException e) {
            throw new SendFailedException("Không gửi được thư", e);
        }
    }
}
