package com.farol.service;

import org.springframework.beans.factory.annotation.Value;
import java.util.concurrent.Semaphore;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

/**
 * Em cada "tick" curto, reivindica no banco os monitores vencidos ({@link MonitorClaimService}) e
 * dispara as checagens em threads virtuais. Não guarda estado em memória: pode haver várias
 * instâncias da aplicação sem duplicar checagens nem alertas.
 */
@Component
@ConditionalOnProperty(name = "uptime.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class MonitorScheduler {

    private static final Logger log = LoggerFactory.getLogger(MonitorScheduler.class);
    private static final int CLAIM_BATCH = 200;
    private static final int MAX_BATCHES_PER_TICK = 10;

    private final MonitorClaimService claims;
    private final MonitorCheckRunner runner;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    /** Limita as checagens simultâneas; só reivindicamos o que há vaga para executar. */
    private final Semaphore permits;

    public MonitorScheduler(MonitorClaimService claims, MonitorCheckRunner runner,
                            @Value("${uptime.scheduler.max-concurrent-checks:100}") int maxConcurrent) {
        this.permits = new Semaphore(Math.max(1, maxConcurrent));
        this.claims = claims;
        this.runner = runner;
    }

    @Scheduled(fixedDelayString = "PT${uptime.scheduler.tick-seconds:5}S", initialDelayString = "PT5S")
    public void tick() {
        try {
            for (int batch = 0; batch < MAX_BATCHES_PER_TICK; batch++) {
                int free = Math.min(CLAIM_BATCH, permits.availablePermits());
                if (free == 0) {
                    break;
                }
                List<UUID> ids = claims.claimDue(free);
                permits.acquireUninterruptibly(ids.size());
                ids.forEach(this::submit);
                if (ids.size() < free) {
                    break;
                }
            }
        } catch (RuntimeException e) {
            log.error("Erro no loop do scheduler", e); // o scheduler nunca deve morrer por erro pontual
        }
    }

    private void submit(UUID id) {
        try {
            executor.submit(() -> {
                try {
                    runner.run(id);
                } catch (RuntimeException e) {
                    log.error("Falha na checagem do monitor {}", id, e);
                } finally {
                    permits.release();
                }
            });
        } catch (RuntimeException e) {
            permits.release();
            log.error("Falha ao agendar checagem do monitor {}", id, e);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown(); // deixa as checagens em andamento terminarem
        try {
            if (!executor.awaitTermination(20, java.util.concurrent.TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
