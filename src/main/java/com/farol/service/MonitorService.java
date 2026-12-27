package com.farol.service;

import com.farol.domain.Incident;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.farol.config.UptimeProperties;
import com.farol.domain.Monitor;
import com.farol.dto.HistoryBucket;
import com.farol.dto.IncidentResponse;
import com.farol.dto.MonitorHistory;
import com.farol.dto.MonitorRequest;
import com.farol.dto.MonitorResponse;
import com.farol.dto.MonitorUpdateRequest;
import com.farol.dto.PingLogResponse;
import com.farol.dto.UptimeResponse;
import com.farol.repository.IncidentRepository;
import com.farol.repository.MonitorRepository;
import com.farol.repository.PingLogRepository;

@Service
public class MonitorService {

    /** Intervalo mínimo entre uma checagem e o pedido de "verificar agora". */
    private static final int CHECK_NOW_MIN_GAP_SECONDS = 10;

    private final MonitorRepository monitors;
    private final PingLogRepository pingLogs;
    private final IncidentRepository incidents;
    private final UrlGuard guard;
    private final UptimeProperties props;
    private final EmailConfirmations confirmations;

    public MonitorService(MonitorRepository monitors, PingLogRepository pingLogs, IncidentRepository incidents,
                          UrlGuard guard, UptimeProperties props,
                          EmailConfirmations confirmations) {
        this.confirmations = confirmations;
        this.monitors = monitors;
        this.pingLogs = pingLogs;
        this.incidents = incidents;
        this.guard = guard;
        this.props = props;
    }

    /** Rejeita URLs de monitor/webhook que apontem para a rede interna (SSRF). */
    private void validateTargets(String url, String webhookUrl) {
        try {
            if (url != null) {
                guard.checkTarget(url);
            }
            if (webhookUrl != null && !webhookUrl.isBlank()) {
                guard.checkSyntax(webhookUrl);
            }
        } catch (UnsafeUrlException e) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
    }

    private Monitor owned(UUID userId, UUID monitorId) {
        return monitors.findByIdAndUserId(monitorId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Monitor não encontrado"));
    }

    @Transactional
    public MonitorResponse setRecoveryThreshold(UUID userId, UUID monitorId, int value) {
        Monitor m = owned(userId, monitorId);
        m.setRecoveryThreshold(value);
        return MonitorResponse.from(m);
    }

    /** minutes = 0 encerra a manutenção. */
    @Transactional
    public MonitorResponse setMaintenance(UUID userId, UUID monitorId, int minutes) {
        Monitor m = owned(userId, monitorId);
        m.setMaintenanceFrom(null);
        m.setMaintenanceUntil(minutes == 0 ? null : Instant.now().plusSeconds(minutes * 60L));
        return MonitorResponse.from(m);
    }

    @Transactional
    public MonitorResponse scheduleMaintenance(UUID userId, UUID monitorId, Instant from, Instant until) {
        Monitor m = owned(userId, monitorId);
        if (from == null || until == null || !until.isAfter(from) || !until.isAfter(Instant.now())
                || Duration.between(from, until).compareTo(Duration.ofDays(7)) > 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Informe início e fim futuros, com no máximo 7 dias de duração");
        }
        m.setMaintenanceFrom(from);
        m.setMaintenanceUntil(until);
        return MonitorResponse.from(m);
    }

    @Transactional
    public IncidentResponse acknowledge(UUID userId, UUID monitorId, UUID incidentId) {
        owned(userId, monitorId);
        Incident incident = incidents.findById(incidentId)
                .filter(i -> i.getMonitorId().equals(monitorId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Incidente não encontrado"));
        if (incident.getResolvedAt() != null) {
            throw new ApiException(HttpStatus.CONFLICT, "Este incidente já foi resolvido");
        }
        incident.acknowledge(Instant.now());
        return IncidentResponse.from(incident);
    }

    /** Caminho secreto que o job chama; null se o monitor não for do tipo heartbeat. */
    @Transactional(readOnly = true)
    public String heartbeatPath(UUID userId, UUID monitorId) {
        Monitor m = owned(userId, monitorId);
        return m.getUrl().startsWith(Heartbeats.SCHEME) && m.getHeartbeatToken() != null
                ? "/api/v1/public/heartbeat/" + m.getHeartbeatToken() : null;
    }

    private static void prepareHeartbeat(Monitor m) {
        if (m.getUrl().startsWith(Heartbeats.SCHEME)) {
            if (m.getHeartbeatToken() == null) {
                m.setHeartbeatToken(Heartbeats.newToken());
            }
            m.setLastHeartbeatAt(Instant.now()); // o primeiro prazo conta a partir de agora
        }
    }

    private static String normalizeMethod(String method) {
        return method == null || method.isBlank() ? null : method.trim().toUpperCase(Locale.ROOT);
    }

    /** Palavra-chave exige ler o corpo, o que só faz sentido com GET. */
    private static void validateCheckOptions(String method, String keyword) {
        if (keyword != null && !"GET".equals(method)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "A verificação de palavra-chave exige o método GET");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @Transactional(readOnly = true)
    public List<MonitorResponse> list(UUID userId) {
        return monitors.findByUserIdOrderByCreatedAtDesc(userId).stream().map(MonitorResponse::from).toList();
    }

    @Transactional
    public MonitorResponse create(UUID userId, MonitorRequest r) {
        int max = props.limits().maxMonitorsPerUser();
        if (max > 0 && monitors.countByUserId(userId) >= max) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Limite de " + max + " monitores por conta atingido");
        }
        validateTargets(r.url(), r.notifyWebhookUrl());
        String method = normalizeMethod(r.httpMethod());
        String keyword = blankToNull(r.expectedKeyword());
        validateCheckOptions(method == null ? "GET" : method, keyword);
        Monitor m = new Monitor(userId, r.name().trim(), r.url().trim());
        if (method != null) m.setHttpMethod(method);
        m.setExpectedKeyword(keyword);
        if (r.intervalSeconds() != null) m.setIntervalSeconds(r.intervalSeconds());
        if (r.timeoutSeconds() != null) m.setTimeoutSeconds(r.timeoutSeconds());
        if (r.expectedStatusCode() != null) m.setExpectedStatusCode(r.expectedStatusCode());
        if (r.isActive() != null) m.setActive(r.isActive());
        if (r.failureThreshold() != null) m.setFailureThreshold(r.failureThreshold());
        m.setNotifyWebhookUrl(blankToNull(r.notifyWebhookUrl()));
        m.setNotifyEmail(blankToNull(r.notifyEmail()));
        prepareHeartbeat(m);
        Monitor saved = monitors.save(m);
        confirmations.request(userId, saved.getNotifyEmail());
        return MonitorResponse.from(saved);
    }

    @Transactional
    public MonitorResponse update(UUID userId, UUID monitorId, MonitorUpdateRequest r) {
        Monitor m = owned(userId, monitorId);
        validateTargets(r.url(), r.notifyWebhookUrl());
        String newMethod = normalizeMethod(r.httpMethod());
        String effectiveMethod = newMethod != null ? newMethod : m.getHttpMethod();
        String effectiveKeyword = r.expectedKeyword() != null ? blankToNull(r.expectedKeyword()) : m.getExpectedKeyword();
        validateCheckOptions(effectiveMethod, effectiveKeyword);
        m.setHttpMethod(effectiveMethod);
        m.setExpectedKeyword(effectiveKeyword);
        if (r.name() != null) m.setName(r.name().trim());
        if (r.url() != null && !r.url().trim().equals(m.getUrl())) {
            m.setUrl(r.url().trim());
            prepareHeartbeat(m);
            // histórico de estado pertence à URL antiga: recomeça do zero
            m.setConsecutiveFailures(0);
            m.setConsecutiveSuccesses(0);
            m.setLastStatus(null);
            m.setNextCheckAt(null); // checa a nova URL já no próximo tick
        }
        if (r.intervalSeconds() != null) m.setIntervalSeconds(r.intervalSeconds());
        if (r.timeoutSeconds() != null) m.setTimeoutSeconds(r.timeoutSeconds());
        if (r.expectedStatusCode() != null) m.setExpectedStatusCode(r.expectedStatusCode());
        if (r.isActive() != null) {
            if (r.isActive() && !m.isActive()) {
                m.setNextCheckAt(null); // reativado: vence imediatamente
            }
            m.setActive(r.isActive());
        }
        if (r.failureThreshold() != null) m.setFailureThreshold(r.failureThreshold());
        if (r.notifyWebhookUrl() != null) m.setNotifyWebhookUrl(blankToNull(r.notifyWebhookUrl()));
        if (r.notifyEmail() != null) m.setNotifyEmail(blankToNull(r.notifyEmail()));
        if (r.notifyEmail() != null) confirmations.request(userId, m.getNotifyEmail());
        return MonitorResponse.from(m);
    }

    /**
     * Pede uma checagem imediata: o monitor passa a estar "vencido" e o agendador o pega no próximo tick
     * (alguns segundos), com o mesmo fluxo de incidentes e alertas de qualquer checagem. Limitado por
     * monitor para que a chamada não vire um jeito de contornar o intervalo mínimo.
     */
    @Transactional
    public MonitorResponse checkNow(UUID userId, UUID monitorId) {
        Monitor m = owned(userId, monitorId);
        if (!m.isActive()) {
            throw new ApiException(HttpStatus.CONFLICT, "Monitor pausado: retome-o antes de verificar");
        }
        Instant last = m.getLastCheckedAt();
        if (last != null && last.isAfter(Instant.now().minusSeconds(CHECK_NOW_MIN_GAP_SECONDS))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Este monitor foi verificado há instantes. Aguarde alguns segundos.");
        }
        m.setNextCheckAt(null);
        return MonitorResponse.from(m);
    }

    @Transactional
    public void delete(UUID userId, UUID monitorId) {
        Monitor m = owned(userId, monitorId);
        pingLogs.deleteByMonitorId(monitorId);
        incidents.deleteByMonitorId(monitorId);
        monitors.delete(m);
    }

    @Transactional(readOnly = true)
    public List<PingLogResponse> logs(UUID userId, UUID monitorId, int hours, int limit) {
        owned(userId, monitorId);
        Instant since = Instant.now().minus(Duration.ofHours(hours));
        return pingLogs.findByMonitorIdAndCreatedAtGreaterThanEqualOrderByCreatedAtDesc(
                monitorId, since, PageRequest.of(0, limit)).stream().map(PingLogResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public UptimeResponse uptime(UUID userId, UUID monitorId, int days) {
        owned(userId, monitorId);
        Instant since = Instant.now().minus(Duration.ofDays(days));
        long total = pingLogs.countByMonitorIdAndCreatedAtGreaterThanEqualAndInMaintenanceFalse(monitorId, since);
        long up = pingLogs.countByMonitorIdAndCreatedAtGreaterThanEqualAndUpTrueAndInMaintenanceFalse(monitorId, since);
        Double avg = pingLogs.averageLatencyOfSuccessful(monitorId, since);
        double pct = total > 0 ? (double) up / total * 100.0 : 0.0;
        return new UptimeResponse(monitorId.toString(), days, total, up,
                round(pct, 3), round(avg == null ? 0.0 : avg, 2));
    }

    /** Série histórica agregada em buckets (a agregação roda no banco), para gráficos de disponibilidade e latência. */
    @Transactional(readOnly = true)
    public MonitorHistory history(UUID userId, UUID monitorId, int hours, int bucketMinutes) {
        owned(userId, monitorId);
        Instant since = Instant.now().minus(Duration.ofHours(hours));
        List<HistoryBucket> result = new ArrayList<>();
        for (Object[] row : pingLogs.historyBuckets(monitorId, since, bucketMinutes)) {
            int total = ((Number) row[1]).intValue();
            int upCount = ((Number) row[2]).intValue();
            double avg = ((Number) row[3]).doubleValue();
            double p95 = ((Number) row[4]).doubleValue();
            result.add(new HistoryBucket(toInstant(row[0]), total, upCount,
                    round(total > 0 ? (double) upCount / total * 100.0 : 0.0, 2), round(avg, 2), round(p95, 2)));
        }
        return new MonitorHistory(monitorId, bucketMinutes, hours, result);
    }

    /** Tipos que drivers/Hibernate podem devolver para timestamptz em consultas nativas. */
    private static Instant toInstant(Object value) {
        if (value instanceof Instant i) {
            return i;
        }
        if (value instanceof java.time.OffsetDateTime o) {
            return o.toInstant();
        }
        if (value instanceof java.sql.Timestamp t) {
            return t.toInstant();
        }
        if (value instanceof java.util.Date d) {
            return d.toInstant();
        }
        throw new IllegalStateException("Tipo de data inesperado: " + (value == null ? null : value.getClass()));
    }

    @Transactional(readOnly = true)
    public List<IncidentResponse> incidents(UUID userId, UUID monitorId, int limit) {
        owned(userId, monitorId);
        return incidents.findByMonitorIdOrderByStartedAtDesc(monitorId, PageRequest.of(0, limit))
                .stream().map(IncidentResponse::from).toList();
    }

    /**
     * Uptime de todos os monitores do usuário em uma única consulta agregada (evita N+1 no dashboard).
     * Monitores sem checagens na janela aparecem com zeros.
     */
    @Transactional(readOnly = true)
    public Map<UUID, UptimeResponse> uptimeByMonitor(UUID userId, int days) {
        List<UUID> ids = monitors.findIdsByUserId(userId);
        Map<UUID, UptimeResponse> result = new HashMap<>();
        if (ids.isEmpty()) {
            return result;
        }
        Instant since = Instant.now().minus(Duration.ofDays(days));
        for (Object[] row : pingLogs.summarize(ids, since)) {
            UUID id = (UUID) row[0];
            long total = ((Number) row[1]).longValue();
            long up = row[2] == null ? 0 : ((Number) row[2]).longValue();
            double avg = row[3] == null ? 0.0 : ((Number) row[3]).doubleValue();
            double pct = total > 0 ? (double) up / total * 100.0 : 0.0;
            result.put(id, new UptimeResponse(id.toString(), days, total, up, round(pct, 3), round(avg, 2)));
        }
        for (UUID id : ids) {
            result.computeIfAbsent(id, k -> new UptimeResponse(k.toString(), days, 0, 0, 0.0, 0.0));
        }
        return result;
    }

    private static double round(double v, int places) {
        double f = Math.pow(10, places);
        return Math.round(v * f) / f;
    }
}
