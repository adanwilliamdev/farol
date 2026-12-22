package com.farol.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class TcpTargetTest {
    private final UrlGuard guard = new UrlGuard(false);

    @Test
    void validaAlvosTcp() {
        assertDoesNotThrow(() -> guard.checkTarget("tcp://example.com:443"));
        assertThrows(UnsafeUrlException.class, () -> guard.checkTarget("tcp://example.com"));
        assertThrows(UnsafeUrlException.class, () -> guard.checkTarget("tcp://127.0.0.1:5432"));
        assertThrows(UnsafeUrlException.class, () -> guard.checkSyntax("tcp://example.com:443"));
    }
}
