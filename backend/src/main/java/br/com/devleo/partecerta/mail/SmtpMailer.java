package br.com.devleo.partecerta.mail;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

/**
 * Envia pelo SMTP configurado em spring.mail.* (no dev, o Mailpit do docker-compose).
 *
 * <p>O envio roda em segundo plano: a requisição não espera o servidor de e-mail. Isso também evita que o tempo de
 * resposta do "esqueci minha senha" revele se o e-mail tem conta (com conta haveria envio, sem conta não).
 */
@Component
public class SmtpMailer implements Mailer {

    private static final Logger log = LoggerFactory.getLogger(SmtpMailer.class);

    private final JavaMailSender sender;
    private final String from;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public SmtpMailer(JavaMailSender sender, @Value("${partecerta.mail-from}") String from) {
        this.sender = sender;
        this.from = from;
    }

    @Override
    public void send(String to, Email email) {
        executor.execute(() -> {
            try {
                MimeMessage message = sender.createMimeMessage();
                // multipart/alternative: o leitor de e-mail mostra o HTML e, se não souber, o texto puro
                MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
                helper.setFrom(from);
                helper.setTo(to);
                helper.setSubject(email.subject());
                helper.setText(email.text(), email.html());
                sender.send(message);
            } catch (MessagingException | RuntimeException e) {
                // sem o assunto: nos e-mails de código, ele traz o próprio código
                log.error("Falha ao enviar e-mail", e);
            }
        });
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
