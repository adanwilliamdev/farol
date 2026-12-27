package com.farol.service;

import java.util.concurrent.TimeoutException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Checagem HTTP com proteção SSRF. Os redirects são seguidos manualmente para validar cada destino,
 * e a validação do IP acontece no resolvedor DNS da própria conexão ({@link SafeHttpClients}).
 * O timeout vale para a checagem inteira, somando todos os saltos.
 *
 * <p>Se o status esperado for um redirect (301/302/303/307/308), o redirect não é seguido e o status
 * da primeira resposta é comparado. Com {@code keyword}, o corpo (até 1 MiB) precisa conter o texto.
 */
@Component
public class SafeHttpChecker implements HttpChecker, DisposableBean {

    private static final int MAX_REDIRECTS = 5;
    private static final int MAX_BODY_BYTES = 1 << 20;

    private final UrlGuard guard;
    private final CloseableHttpClient client;
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("check-deadline").factory());

    public SafeHttpChecker(UrlGuard guard) {
        this.guard = guard;
        this.client = SafeHttpClients.create(guard);
    }

    @Override
    public CheckResult check(CheckSpec spec) {
        long start = System.nanoTime();
        if (spec.url().startsWith("tcp://")) {
            return checkTcp(spec, start);
        }
        if (spec.url().startsWith("dns://")) {
            return checkDns(spec, start);
        }
        long deadline = start + spec.timeoutSeconds() * 1_000_000_000L;
        String method = spec.method() == null ? "GET" : spec.method();
        boolean wantsKeyword = spec.keyword() != null && !spec.keyword().isBlank() && method.equals("GET");
        try {
            URI uri = URI.create(spec.url());
            for (int hop = 0; ; hop++) {
                guard.checkSyntax(uri.toString()); // esquema, localhost e IP literal; o resolvedor cobre o resto
                long remainingMs = (deadline - System.nanoTime()) / 1_000_000;
                if (remainingMs <= 0) {
                    return new CheckResult(null, elapsedMs(start), false, "Tempo limite excedido");
                }
                HttpUriRequestBase request = new HttpUriRequestBase(method, uri);
                request.setConfig(RequestConfig.custom()
                        .setConnectTimeout(Timeout.of(remainingMs, TimeUnit.MILLISECONDS))
                        .setConnectionRequestTimeout(Timeout.of(remainingMs, TimeUnit.MILLISECONDS))
                        .setResponseTimeout(Timeout.of(remainingMs, TimeUnit.MILLISECONDS))
                        .build());

                // o timeout de resposta vale por leitura; o cancelamento garante o prazo total
                ScheduledFuture<?> abort = watchdog.schedule(() -> { request.cancel(); }, remainingMs,
                        TimeUnit.MILLISECONDS);
                try (ClassicHttpResponse response = client.executeOpen(null, request, null)) {
                    int status = response.getCode();
                    Header location = response.getFirstHeader("Location");
                    if (isRedirect(status) && location != null && !isRedirect(spec.expectedStatusCode())) {
                        if (hop >= MAX_REDIRECTS) {
                            return new CheckResult(status, elapsedMs(start), false,
                                    "Redirecionamentos demais (máx. " + MAX_REDIRECTS + ")");
                        }
                        uri = uri.resolve(location.getValue());
                        continue;
                    }
                    boolean statusOk = status == spec.expectedStatusCode();
                    if (statusOk && wantsKeyword && !bodyContains(response.getEntity(), spec.keyword())) {
                        if (System.nanoTime() >= deadline) {
                            return timedOut(start);
                        }
                        return new CheckResult(status, elapsedMs(start), false,
                                "Palavra-chave \"" + spec.keyword() + "\" não encontrada na resposta");
                    }
                    return new CheckResult(status, elapsedMs(start), statusOk, null);
                } finally {
                    abort.cancel(false);
                }
            }
        } catch (UnsafeUrlException e) {
            return blocked(start, e);
        } catch (IOException | IllegalArgumentException e) {
            if (System.nanoTime() >= deadline) {
                return timedOut(start);
            }
            Throwable unsafe = findUnsafe(e);
            if (unsafe != null) {
                return blocked(start, (UnsafeUrlException) unsafe);
            }
            return new CheckResult(null, elapsedMs(start), false,
                    e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()));
        }
    }

    private static CheckResult timedOut(long start) {
        return new CheckResult(null, elapsedMs(start), false, "Tempo limite excedido");
    }

    /** "up" = o nome resolve. O prazo vale mesmo que o resolvedor do sistema demore. */
    private CheckResult checkDns(CheckSpec spec, long start) {
        String host = URI.create(spec.url()).getHost();
        FutureTask<InetAddress[]> lookup = new FutureTask<>(() -> InetAddress.getAllByName(host));
        Thread.ofVirtual().start(lookup);
        try {
            guard.requireAllowed(lookup.get(spec.timeoutSeconds(), TimeUnit.SECONDS));
            return new CheckResult(null, elapsedMs(start), true, null);
        } catch (UnsafeUrlException e) {
            return blocked(start, e);
        } catch (TimeoutException e) {
            lookup.cancel(true);
            return timedOut(start);
        } catch (ExecutionException e) {
            return new CheckResult(null, elapsedMs(start), false, "Falha DNS: " + e.getCause().getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return timedOut(start);
        }
    }

    /** "up" = a porta aceitou a conexão. O timeout vale para todos os IPs somados. */
    private CheckResult checkTcp(CheckSpec spec, long start) {
        if (spec.keyword() != null && !spec.keyword().isBlank()) {
            return new CheckResult(null, 0, false, "Palavra-chave não se aplica a monitores TCP");
        }
        try {
            guard.checkTarget(spec.url());
            URI uri = URI.create(spec.url());
            InetAddress[] addresses = InetAddress.getAllByName(uri.getHost());
            guard.requireAllowed(addresses); // conecta exatamente nos IPs validados
            long deadline = start + spec.timeoutSeconds() * 1_000_000_000L;
            IOException last = null;
            for (InetAddress address : addresses) {
                int remaining = (int) ((deadline - System.nanoTime()) / 1_000_000);
                if (remaining <= 0) {
                    break;
                }
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(address, uri.getPort()), remaining);
                    return new CheckResult(null, elapsedMs(start), true, null);
                } catch (IOException e) {
                    last = e;
                }
            }
            return new CheckResult(null, elapsedMs(start), false,
                    last == null ? "Tempo limite excedido" : "Falha TCP: " + last.getMessage());
        } catch (UnsafeUrlException e) {
            return blocked(start, e);
        } catch (IOException | IllegalArgumentException e) {
            return new CheckResult(null, elapsedMs(start), false, "Falha TCP: " + e.getMessage());
        }
    }

    private static boolean bodyContains(HttpEntity entity, String keyword) throws IOException {
        if (entity == null) {
            return false;
        }
        try (InputStream in = entity.getContent()) {
            String body = new String(in.readNBytes(MAX_BODY_BYTES), StandardCharsets.UTF_8);
            return body.contains(keyword);
        }
    }

    private static Throwable findUnsafe(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof UnsafeUrlException) {
                return c;
            }
        }
        return null;
    }

    private static CheckResult blocked(long start, UnsafeUrlException e) {
        return new CheckResult(null, elapsedMs(start), false, "Destino bloqueado: " + e.getMessage());
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static double elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000.0;
    }

    @Override
    public void destroy() throws IOException {
        watchdog.shutdownNow();
        client.close();
    }
}
