package com.farol.service;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

import com.farol.domain.Monitor;

/** Monitores {@code heartbeat://nome?period=segundos}: o job avisa que rodou; o silêncio é a falha. */
public final class Heartbeats {

    public static final String SCHEME = "heartbeat://";
    private static final int DEFAULT_PERIOD = 3600;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Heartbeats() {
    }

    static String newToken() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** Período em segundos, de 60 a 30 dias. */
    static int period(String url) {
        String query = URI.create(url).getQuery();
        if (query == null) {
            return DEFAULT_PERIOD;
        }
        if (!query.matches("period=\\d{1,7}")) {
            throw new UnsafeUrlException("Use heartbeat://nome?period=segundos");
        }
        int period = Integer.parseInt(query.substring("period=".length()));
        if (period < 60 || period > 2_592_000) {
            throw new UnsafeUrlException("O período deve ficar entre 60 e 2592000 segundos");
        }
        return period;
    }

    static CheckResult evaluate(Monitor m, Instant now) {
        Instant last = m.getLastHeartbeatAt() != null ? m.getLastHeartbeatAt() : m.getCreatedAt();
        long silent = Duration.between(last, now).getSeconds();
        boolean up = silent <= period(m.getUrl());
        return new CheckResult(null, 0, up, up ? null : "Sem sinal há " + silent + " s");
    }
}
