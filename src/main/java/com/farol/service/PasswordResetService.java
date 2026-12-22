package com.farol.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.farol.repository.RefreshTokenRepository;

/** Link de uso único, válido por 30 minutos, no máximo um a cada 15 minutos por conta. */
@Service
public class PasswordResetService {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final RefreshTokenRepository refreshTokens;
    private final ObjectProvider<JavaMailSender> mail;
    private final String from;
    private final String publicUrl;

    public PasswordResetService(JdbcTemplate jdbc, PasswordEncoder encoder, RefreshTokenRepository refreshTokens,
                                ObjectProvider<JavaMailSender> mail,
                                @Value("${uptime.notifications.mail-from}") String from,
                                @Value("${uptime.public-url:http://localhost:8080}") String publicUrl) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.refreshTokens = refreshTokens;
        this.mail = mail;
        this.from = from;
        this.publicUrl = publicUrl;
    }

    /** Não informa se o e-mail existe: quem chama responde sempre da mesma forma. */
    public void request(String email) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null || email == null || email.isBlank()) {
            return;
        }
        String to = email.trim().toLowerCase(Locale.ROOT);
        List<UUID> ids = jdbc.queryForList("select id from users where email = ?", UUID.class, to);
        if (ids.isEmpty()) {
            return;
        }
        String token = UUID.randomUUID().toString();
        int saved = jdbc.update("insert into password_resets (user_id, token_hash, sent_at, expires_at) "
                + "values (?, ?, now(), now() + interval '30 minutes') on conflict (user_id) do update "
                + "set token_hash = excluded.token_hash, sent_at = now(), expires_at = excluded.expires_at "
                + "where password_resets.sent_at < now() - interval '15 minutes'", ids.get(0), hash(token));
        if (saved == 0) {
            return;
        }
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(from);
        msg.setTo(to);
        msg.setSubject("[Farol] Redefinição de senha");
        msg.setText("Para criar uma nova senha (link válido por 30 minutos):\n" + publicUrl
                + "/reset-password?token=" + token + "\n\nSe você não pediu isso, ignore esta mensagem.");
        Thread.ofVirtual().start(() -> {
            try {
                sender.send(msg);
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(PasswordResetService.class).warn("Falha ao enviar redefinição: {}", e.toString());
            }
        });
    }

    @Transactional
    public void reset(String token, String password) {
        if (password == null || password.length() < 8 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "A senha deve ter entre 8 e 72 caracteres");
        }
        // apaga e devolve numa só instrução: o mesmo token não vale duas vezes
        List<UUID> ids = token == null ? List.of() : jdbc.queryForList(
                "delete from password_resets where token_hash = ? and expires_at > now() returning user_id",
                UUID.class, hash(token));
        if (ids.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Link inválido ou expirado");
        }
        jdbc.update("update users set hashed_password = ? where id = ?", encoder.encode(password), ids.get(0));
        refreshTokens.revokeAllForUser(ids.get(0), Instant.now());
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
