package com.farol.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class SslExpiryLevelTest {
    @Test
    void escolheOLimiar() {
        assertNull(SslExpiryMonitor.level(Duration.ofDays(31)));
        assertEquals(30, SslExpiryMonitor.level(Duration.ofDays(30)));
        assertEquals(7, SslExpiryMonitor.level(Duration.ofDays(5)));
        assertEquals(1, SslExpiryMonitor.level(Duration.ofHours(3)));
    }
}
