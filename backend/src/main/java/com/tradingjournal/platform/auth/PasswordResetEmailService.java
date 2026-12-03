package com.tradingjournal.platform.auth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * Dispatches password-reset instructions via SMTP when SMTP_HOST is configured.
 * Never logs plaintext reset tokens or SMTP credentials.
 */
@Slf4j
@Service
public class PasswordResetEmailService {

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final String smtpHost;
    private final String mailFrom;

    public PasswordResetEmailService(
        ObjectProvider<JavaMailSender> mailSenderProvider,
        @Value("${spring.mail.host:}") String smtpHost,
        @Value("${app.auth.mail-from:no-reply@meridianledger.local}") String mailFrom
    ) {
        this.mailSenderProvider = mailSenderProvider;
        this.smtpHost = smtpHost != null ? smtpHost.trim() : "";
        this.mailFrom = mailFrom != null && !mailFrom.isBlank() ? mailFrom.trim() : "no-reply@meridianledger.local";
    }

    public boolean isSmtpConfigured() {
        return !smtpHost.isEmpty() && mailSenderProvider.getIfAvailable() != null;
    }

    public boolean sendResetEmail(String recipientEmail, String fullName, String resetUrl) {
        if (!isSmtpConfigured()) {
            return false;
        }
        JavaMailSender sender = mailSenderProvider.getIfAvailable();
        if (sender == null) {
            return false;
        }
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(mailFrom);
            message.setTo(recipientEmail);
            message.setSubject("Meridian Ledger — Reset your password");
            message.setText(
                "Hello " + fullName + ",\n\n"
                    + "We received a request to reset your Meridian Ledger password.\n"
                    + "Use the link below within 15 minutes to choose a new password:\n\n"
                    + resetUrl + "\n\n"
                    + "If you did not request this reset, you can safely ignore this email.\n"
            );
            sender.send(message);
            return true;
        } catch (Exception ex) {
            log.error("Failed to send password reset email via SMTP host {}", smtpHost, ex);
            return false;
        }
    }
}
