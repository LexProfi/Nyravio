/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.notification;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class SmtpNotificationServiceTest {
    @Test void sendsRealResetLink() {
        JavaMailSender sender = mock(JavaMailSender.class);
        SmtpNotificationService service = new SmtpNotificationService(
                sender, "noreply@example.com", "https://ai.example.com/");
        service.sendPasswordResetNotification("alice@example.com", "a&b", "tenant-1");
        ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(mail.capture());
        org.assertj.core.api.Assertions.assertThat(mail.getValue().getText())
                .contains("https://ai.example.com/reset-password?token=a%26b");
    }

    @Test void rejectsUnencryptedResetUrl() {
        assertThatThrownBy(() -> new SmtpNotificationService(mock(JavaMailSender.class),
                "noreply@example.com", "http://invalid.example.com"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
