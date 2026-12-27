package com.farol.service;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Canais de alerta reutilizáveis, além do e-mail e webhook de cada monitor. Cada envio tem seu reenvio. */
@Service
public class AlertChannelService {

    private static final int MAX_CHANNELS = 10;

    public record Channel(UUID id, String name, String type, String target) { }

    private record Delivery(UUID incidentId, UUID channelId, String kind, UUID userId, String type, String target,
                            String monitorName, String url, String cause) { }

    private final JdbcTemplate jdbc;
    private final UrlGuard guard;
    private final NotificationService notifications;
    private final EmailConfirmations confirmations;

    public AlertChannelService(JdbcTemplate jdbc, UrlGuard guard, NotificationService notifications,
                               EmailConfirmations confirmations) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.notifications = notifications;
        this.confirmations = confirmations;
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    public List<Channel> list(UUID userId) {
        return jdbc.query("select id, name, type, target from alert_channels where user_id = ? order by name",
                (rs, n) -> new Channel(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4)),
                userId);
    }

    public Channel create(UUID userId, String name, String type, String target) {
        if (name == null || name.isBlank() || name.length() > 80 || target == null || target.isBlank()
                || target.length() > 500) {
            throw invalid("Informe nome (até 80) e destino (até 500)");
        }
        String value = target.trim();
        if ("WEBHOOK".equals(type)) {
            try {
                guard.checkSyntax(value);
            } catch (UnsafeUrlException e) {
                throw invalid(e.getMessage());
            }
        } else if (!"EMAIL".equals(type) || !value.matches("[^@\\s,;]+@[^@\\s,;]+")) {
            throw invalid("Use type EMAIL ou WEBHOOK com um destino válido");
        }
        if (list(userId).size() >= MAX_CHANNELS) {
            throw invalid("Limite de " + MAX_CHANNELS + " canais por conta");
        }
        UUID id = UUID.randomUUID();
        jdbc.update("insert into alert_channels (id, user_id, name, type, target) values (?, ?, ?, ?, ?)",
                id, userId, name.trim(), type, value);
        if ("EMAIL".equals(type)) {
            confirmations.request(userId, value);
        }
        return new Channel(id, name.trim(), type, value);
    }

    public void delete(UUID userId, UUID channelId) {
        if (jdbc.update("delete from alert_channels where id = ? and user_id = ?", channelId, userId) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Canal não encontrado");
        }
    }

    /** Substitui os canais do monitor. */
    @Transactional
    public void assign(UUID userId, UUID monitorId, List<UUID> channelIds) {
        Integer owned = jdbc.queryForObject("select count(*) from monitors where id = ? and user_id = ?",
                Integer.class, monitorId, userId);
        if (owned == null || owned == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Monitor não encontrado");
        }
        jdbc.update("delete from monitor_channels where monitor_id = ?", monitorId);
        for (UUID channelId : channelIds == null ? List.<UUID>of() : channelIds.stream().distinct().toList()) {
            if (jdbc.update("insert into monitor_channels (monitor_id, channel_id) "
                    + "select ?, id from alert_channels where id = ? and user_id = ?",
                    monitorId, channelId, userId) == 0) {
                throw new ApiException(HttpStatus.NOT_FOUND, "Canal não encontrado");
            }
        }
    }

    /** Chamado dentro da transação que abre ou resolve o incidente. */
    public void enqueue(UUID incidentId, UUID monitorId, NotificationService.EventKind kind) {
        jdbc.update("insert into channel_deliveries (incident_id, channel_id, kind) "
                + "select ?, channel_id, ? from monitor_channels where monitor_id = ?",
                incidentId, kind.name(), monitorId);
    }

    public void dispatch() {
        var due = jdbc.query("select d.incident_id, d.channel_id, d.kind, c.user_id, c.type, c.target, m.name, m.url, "
                + "i.cause from channel_deliveries d join alert_channels c on c.id = d.channel_id "
                + "join incidents i on i.id = d.incident_id join monitors m on m.id = i.monitor_id "
                + "where d.sent_at is null and d.attempts < 5 and d.next_attempt_at <= now() "
                + "and d.created_at > now() - interval '24 hours' "
                // abertura de incidente já resolvido perdeu o sentido
                + "and not (d.kind = 'OPENED' and i.resolved_at is not null) order by d.next_attempt_at limit 100",
                (rs, n) -> new Delivery(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6), rs.getString(7),
                        rs.getString(8), rs.getString(9)));
        due.forEach(this::send);
    }

    private void send(Delivery d) {
        boolean isEmail = "EMAIL".equals(d.type());
        String email = isEmail ? confirmations.allowed(d.userId(), d.target()) : null;
        if (isEmail && email == null) {
            // ainda não confirmado: adia sem gastar uma das tentativas
            jdbc.update("update channel_deliveries set next_attempt_at = now() + interval '1 minute' "
                    + "where incident_id = ? and channel_id = ? and kind = ? and sent_at is null",
                    d.incidentId(), d.channelId(), d.kind());
            return;
        }
        // reivindica e já agenda o próximo reenvio (2, 4, 8, 16 min)
        if (jdbc.update("update channel_deliveries set attempts = attempts + 1, "
                + "next_attempt_at = now() + interval '1 minute' * power(2, attempts + 1) "
                + "where incident_id = ? and channel_id = ? and kind = ? and sent_at is null "
                + "and next_attempt_at <= now()", d.incidentId(), d.channelId(), d.kind()) == 0) {
            return;
        }
        var kind = NotificationService.EventKind.valueOf(d.kind());
        if (notifications.notify(kind, d.monitorName(), d.url(), isEmail ? null : d.target(), email,
                kind == NotificationService.EventKind.OPENED ? d.cause() : null)) {
            jdbc.update("update channel_deliveries set sent_at = now() "
                    + "where incident_id = ? and channel_id = ? and kind = ?", d.incidentId(), d.channelId(), d.kind());
        }
    }
}
