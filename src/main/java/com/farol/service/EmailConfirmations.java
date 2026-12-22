package com.farol.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/** Alertas por e-mail só vão para endereços cujo dono clicou no link de confirmação. */
@Service
public class EmailConfirmations {

    private final JdbcTemplate jdbc;
    private final ObjectProvider<JavaMailSender> mail;
    private final String from;
    private final String publicUrl;

    public EmailConfirmations(JdbcTemplate jdbc, ObjectProvider<JavaMailSender> mail,
                              @Value("${uptime.notifications.mail-from}") String from,
                              @Value("${uptime.public-url:http://localhost:8080}") String publicUrl) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.from = from;
        this.publicUrl = publicUrl;
    }

    /** Envia o link, no máximo 1 por hora por destinatário e 5 pendentes por conta. */
    public void request(UUID userId, String email) {
        JavaMailSender sender = mail.getIfAvailable();
        if (email == null || email.isBlank() || sender == null || isConfirmed(userId, email)) {
            return;
        }
        String to = email.trim().toLowerCase(Locale.ROOT);
        Integer blocked = jdbc.queryForObject("select count(*) from email_confirmations where "
                + "(email = ? and confirmed_at is null and sent_at > now() - interval '1 hour') or "
                + "(user_id = ? and email <> ? and confirmed_at is null and sent_at > now() - interval '1 day' "
                + "and (select count(*) from email_confirmations where user_id = ? and confirmed_at is null "
                + "and sent_at > now() - interval '1 day') >= 5)", Integer.class, to, userId, to, userId);
        if (blocked != null && blocked > 0) {
            return;
        }
        String token = UUID.randomUUID().toString();
        jdbc.update("insert into email_confirmations (user_id, email, token_hash, sent_at) values (?, ?, ?, now()) "
                + "on conflict (user_id, email) do update set token_hash = excluded.token_hash, sent_at = now()",
                userId, to, hash(token));
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(from);
        msg.setTo(to);
        msg.setSubject("[Farol] Confirme o recebimento de alertas");
        msg.setText("Para receber alertas do Farol neste endereço, confirme:\n" + publicUrl
                + "/confirm-email?token=" + token + "\n\nSe você não pediu isso, ignore esta mensagem.");
        Thread.ofVirtual().start(() -> {
            try {
                sender.send(msg);
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(EmailConfirmations.class).warn("Falha ao enviar confirmação: {}", e.toString());
            }
        });
    }

    public boolean isConfirmed(UUID userId, String email) {
        Integer n = jdbc.queryForObject("select count(*) from email_confirmations "
                + "where user_id = ? and email = ? and confirmed_at is not null",
                Integer.class, userId, email.trim().toLowerCase(Locale.ROOT));
        return n != null && n > 0;
    }

    /** O endereço, se confirmado; senão {@code null} (o canal é ignorado). */
    public String allowed(UUID userId, String email) {
        return email != null && !email.isBlank() && isConfirmed(userId, email) ? email : null;
    }

    public boolean confirm(String token) {
        return jdbc.update("update email_confirmations set confirmed_at = now() where token_hash = ?",
                hash(token)) > 0;
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
