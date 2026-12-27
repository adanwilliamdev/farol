package com.farol.service;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.security.cert.X509Certificate;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Lê a validade do certificado dos monitores HTTPS e avisa quando faltam 30, 7 e 1 dia. */
@Component
@ConditionalOnProperty(name = "uptime.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class SslExpiryMonitor {

    private static final Logger log = LoggerFactory.getLogger(SslExpiryMonitor.class);
    private static final int TIMEOUT_MS = 5000;

    private record Target(UUID id, UUID userId, String name, String url, String webhook, String email,
                          Integer level) { }

    private final JdbcTemplate jdbc;
    private final UrlGuard guard;
    private final NotificationService notifications;
    private final EmailConfirmations confirmations;

    public SslExpiryMonitor(JdbcTemplate jdbc, UrlGuard guard, NotificationService notifications,
                            EmailConfirmations confirmations) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.notifications = notifications;
        this.confirmations = confirmations;
    }

    private final BackgroundTask task = new BackgroundTask("ssl-expiry", this::run);

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1H")
    void schedule() {
        task.trigger();
    }

    public void run() {
        Timestamp stale = Timestamp.from(Instant.now().minus(Duration.ofHours(12)));
        var targets = jdbc.query("select id, user_id, name, url, notify_webhook_url, notify_email, ssl_alert_level "
                        + "from monitors where is_active and lower(url) like 'https://%' "
                        + "and (ssl_checked_at is null or ssl_checked_at < ?) order by ssl_checked_at nulls first limit 200",
                (rs, n) -> new Target(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getObject(7, Integer.class)),
                stale);
        for (Target t : targets) {
            // reivindica o monitor: com várias instâncias, só uma o processa
            if (jdbc.update("update monitors set ssl_checked_at = ? where id = ? "
                            + "and (ssl_checked_at is null or ssl_checked_at < ?)",
                    Timestamp.from(Instant.now()), t.id(), stale) == 1) {
                check(t);
            }
        }
    }

    private void check(Target t) {
        try {
            Instant expires = expiryOf(URI.create(t.url()));
            Integer level = level(Duration.between(Instant.now(), expires));
            jdbc.update("update monitors set ssl_expires_at = ? where id = ?", Timestamp.from(expires), t.id());
            if (level == null) {
                jdbc.update("update monitors set ssl_alert_level = null where id = ?", t.id());
            } else if (t.level() == null || level < t.level()) {
                boolean sent = notifications.notify(NotificationService.EventKind.SSL_EXPIRING, t.name(), t.url(),
                        t.webhook(), confirmations.allowed(t.userId(), t.email()),
                        "O certificado SSL expira em " + expires);
                if (sent) {
                    jdbc.update("update monitors set ssl_alert_level = ? where id = ?", level, t.id());
                }
            }
        } catch (Exception e) {
            // certificado inválido ou host fora do ar já aparecem na checagem HTTP
            log.warn("Não foi possível ler o certificado do monitor {}: {}", t.id(), e.toString());
        }
    }

    static Integer level(Duration left) {
        long days = left.toDays();
        return days <= 1 ? Integer.valueOf(1) : days <= 7 ? Integer.valueOf(7)
                : days <= 30 ? Integer.valueOf(30) : null;
    }

    private Instant expiryOf(URI uri) throws Exception {
        guard.checkSyntax(uri.toString());
        InetAddress[] addresses = InetAddress.getAllByName(uri.getHost());
        guard.requireAllowed(addresses); // anti-SSRF: conecta no IP já validado
        int port = uri.getPort() == -1 ? 443 : uri.getPort();
        try (Socket plain = new Socket()) {
            plain.connect(new InetSocketAddress(addresses[0], port), TIMEOUT_MS);
            plain.setSoTimeout(TIMEOUT_MS);
            var factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            try (var tls = (SSLSocket) factory.createSocket(plain, uri.getHost(), port, true)) {
                SSLParameters params = tls.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(params);
                tls.startHandshake();
                return ((X509Certificate) tls.getSession().getPeerCertificates()[0]).getNotAfter().toInstant();
            }
        }
    }
}
