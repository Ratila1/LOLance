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
    private final String baseUrl;

    public MailService(JavaMailSender mailSender,
                       @Value("${exchange.mail.from:no-reply@lolance.local}") String from,
                       @Value("${exchange.mail.base-url:http://localhost:8081}") String baseUrl) {
        this.mailSender = mailSender;
        this.from = from;
        this.baseUrl = baseUrl;
    }

    public void sendEmailConfirmation(String to, String token) {
        // Frontend page at /confirm-email reads the token and POSTs it to /api/auth/confirm.
        // Fragment (#token=) keeps the raw token out of server/proxy request logs.
        String link = baseUrl + "/confirm-email#token=" + token;
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject("LOLance: confirm your email");
        message.setText("Confirm your email by opening this link:\n" + link + "\n\nToken: " + token);
        mailSender.send(message);
        log.info("confirmation email sent to={}", to);
    }
}
