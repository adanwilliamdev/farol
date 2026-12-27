package com.farol.service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.farol.domain.Incident;
import com.farol.domain.Monitor;
import com.farol.domain.PingLog;
import com.farol.repository.IncidentRepository;
import com.farol.repository.MonitorRepository;
import com.farol.repository.PingLogRepository;

/**
 * Registra o resultado de uma checagem e decide, de forma transacional, se o monitor
 * mudou de estado.
 *
 * <p>Identificação real de "offline": exige {@code failureThreshold} falhas consecutivas
 * antes de declarar queda (evita falso positivo por falha isolada). A recuperação é
 * reportada imediatamente no primeiro sucesso.
 */
@Service
public class CheckRecorder {

    private final MonitorRepository monitors;
    private final PingLogRepository pingLogs;
    private final IncidentRepository incidents;
    private final EmailConfirmations confirmations;
    private final AlertChannelService channels;

    public CheckRecorder(MonitorRepository monitors, PingLogRepository pingLogs, IncidentRepository incidents,
                         EmailConfirmations confirmations, AlertChannelService channels) {
        this.channels = channels;
        this.confirmations = confirmations;
        this.monitors = monitors;
        this.pingLogs = pingLogs;
        this.incidents = incidents;
    }

    @Transactional
    public CheckOutcome record(UUID monitorId, CheckResult result) {
        Monitor monitor = monitors.lockById(monitorId).orElse(null);
        if (monitor == null || !monitor.isActive()) {
            return CheckOutcome.none();
        }

        PingLog entry = new PingLog(monitorId, result.statusCode(), result.latencyMs(), result.up(),
                result.errorMessage());
        if (monitor.inMaintenance(Instant.now())) {
            entry.markMaintenance(); // fica no histórico, mas fora dos indicadores
        }
        pingLogs.save(entry);
        monitor.setLastCheckedAt(Instant.now());

        if (result.up()) {
            monitor.setConsecutiveFailures(0);
            monitor.setConsecutiveSuccesses(monitor.getConsecutiveSuccesses() + 1);
        } else {
            monitor.setConsecutiveSuccesses(0);
            monitor.setConsecutiveFailures(monitor.getConsecutiveFailures() + 1);
        }

        boolean becameDown = !result.up()
                && !monitor.inMaintenance(Instant.now())
                && !Boolean.FALSE.equals(monitor.getLastStatus())
                && monitor.getConsecutiveFailures() >= monitor.getFailureThreshold();
        // a primeira checagem não espera o limiar de recuperação
        boolean becameUp = result.up() && !Boolean.TRUE.equals(monitor.getLastStatus())
                && (monitor.getLastStatus() == null
                    || monitor.getConsecutiveSuccesses() >= monitor.getRecoveryThreshold());

        if (becameDown) {
            monitor.setLastStatus(false);
        } else if (becameUp) {
            monitor.setLastStatus(true);
        }

        Optional<Incident> open = incidents.findFirstByMonitorIdAndResolvedAtIsNullOrderByStartedAtDesc(monitorId);

        if (becameDown && open.isEmpty()) {
            String cause = result.errorMessage() != null
                    ? result.errorMessage()
                    : "HTTP " + result.statusCode() + " (esperado " + monitor.getExpectedStatusCode() + ")";
            Incident incident = new Incident(monitorId, cause);
            incident.claimFirstAttempt(Instant.now());
            Incident created = incidents.saveAndFlush(incident);
            channels.enqueue(created.getId(), monitorId, NotificationService.EventKind.OPENED);
            return outcome(CheckOutcome.Kind.OPENED, monitor, created.getId(), cause);
        }
        if (becameUp && open.isPresent()) {
            open.get().resolve(Instant.now());
            open.get().claimFirstAttempt(Instant.now());
            channels.enqueue(open.get().getId(), monitorId, NotificationService.EventKind.RESOLVED);
            return outcome(CheckOutcome.Kind.RESOLVED, monitor, open.get().getId(), null);
        }
        return CheckOutcome.none();
    }

    private CheckOutcome outcome(CheckOutcome.Kind kind, Monitor m, UUID incidentId, String cause) {
        return new CheckOutcome(kind, incidentId, m.getId(), m.getUserId(), m.getName(), m.getUrl(),
                m.getNotifyWebhookUrl(), confirmations.allowed(m.getUserId(), m.getNotifyEmail()), cause);
    }
}
