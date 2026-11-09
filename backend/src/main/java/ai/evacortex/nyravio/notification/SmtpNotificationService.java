/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.notification;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "nyravio.notification.smtp.enabled", havingValue = "true")
public class SmtpNotificationService implements NotificationService {
    private final JavaMailSender mailSender;
    private final String senderAddress;
    private final String resetBaseUrl;

    public SmtpNotificationService(JavaMailSender mailSender,
            @Value("${nyravio.notification.smtp.from}") String senderAddress,
            @Value("${nyravio.notification.reset-base-url}") String resetBaseUrl) {
        if (senderAddress == null || senderAddress.isBlank()
                || resetBaseUrl == null || !resetBaseUrl.startsWith("https://")) {
            throw new IllegalArgumentException("SMTP sender and HTTPS reset URL are mandatory");
        }
        this.mailSender = mailSender;
        this.senderAddress = senderAddress;
        this.resetBaseUrl = resetBaseUrl.replaceAll("/+$", "");
    }

    @Override
    public boolean isAvailable() { return true; }

    @Override
    public void sendPasswordResetNotification(String email, String resetToken, String tenantId) {
        String url = resetBaseUrl + "/reset-password?token="
                + URLEncoder.encode(resetToken, StandardCharsets.UTF_8);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(senderAddress);
        message.setTo(email);
        message.setSubject("Nyravio — Reset your password");
        message.setText("A password reset was requested for your Nyravio account."
                + "\n\nUse this link within 15 minutes:\n" + url
                + "\n\nIf you did not request this, ignore this message.");
        mailSender.send(message);
    }
}
