package io.lolance.exchange.infrastructure.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Service
public class MailService {
    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final JavaMailSender mailSender;
    private final String from;

    public MailService(JavaMailSender mailSender,
                       @Value("${exchange.mail.from:no-reply@lolance.local}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    public void sendEmailVerificationCode(String to, String code) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject("LOLance: код подтверждения email");
        message.setText("Ваш код подтверждения LOLance: " + code
                + "\n\nКод действует 10 минут. Никому его не сообщайте."
                + "\nЕсли вы не запрашивали регистрацию, просто проигнорируйте это письмо.");
        mailSender.send(message);
        log.info("confirmation code sent to={}", to);
    }

    public void sendRegistrationAttemptNotice(String to) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject("LOLance: попытка регистрации на ваш email");
        message.setText("Кто-то попытался создать аккаунт LOLance на этот email."
                + "\n\nЕсли это были вы — войдите в существующий аккаунт или восстановите доступ."
                + "\nЕсли это были не вы, никаких действий не требуется: ваш аккаунт в безопасности.");
        mailSender.send(message);
        log.info("registration attempt notice sent to={}", to);
    }
}