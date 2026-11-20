package net.methanium.veiled.telemetry;

import io.sentry.RequestDetails;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

final class TelemetryHttpSender {
    record Response(int status, String rateLimits, String retryAfter) {
        static final Response UNKNOWN = new Response(0, null, null);
    }

    private final RequestDetails request;
    private final int timeoutMillis;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
        Thread.ofPlatform().daemon().name("veiled-telemetry-http").factory());

    TelemetryHttpSender(RequestDetails request, int timeoutMillis) {
        this.request = request;
        this.timeoutMillis = timeoutMillis;
    }

    Future<Response> submit(byte[] bytes, Supplier<ShutdownDeadline> shutdown) {
        var attempt = ShutdownDeadline.afterMillis(timeoutMillis, System::nanoTime);
        return worker.submit(() -> send(bytes, attempt, shutdown));
    }

    private Response send(byte[] bytes, ShutdownDeadline attempt, Supplier<ShutdownDeadline> shutdown) {
        try (var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofMillis(timeoutMillis)).build()) {
            long remaining = remaining(attempt, shutdown.get());
            if (remaining == 0) return Response.UNKNOWN;
            var builder = HttpRequest.newBuilder(request.getUrl().toURI()).timeout(Duration.ofNanos(remaining))
                .header("Content-Type", "application/x-sentry-envelope")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes));
            request.getHeaders().forEach(builder::header);
            var exchange = client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            try {
                HttpResponse<java.io.InputStream> response;
                for (;;) {
                    remaining = remaining(attempt, shutdown.get());
                    if (remaining == 0) throw new TimeoutException();
                    try {
                        response = exchange.get(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(50)), TimeUnit.NANOSECONDS);
                        break;
                    } catch (TimeoutException waiting) {
                        // Recheck the close deadline installed after this request began.
                    }
                }
                try (var body = response.body()) {
                    return new Response(response.statusCode(), response.headers().firstValue("X-Sentry-Rate-Limits").orElse(null),
                        response.headers().firstValue("Retry-After").orElse(null));
                }
            } catch (TimeoutException | CancellationException timeout) {
                exchange.whenComplete((response, failure) -> {
                    if (response != null) try { response.body().close(); }
                    catch (IOException ignored) { }
                });
                exchange.cancel(true);
                client.shutdownNow();
                return Response.UNKNOWN;
            } catch (InterruptedException interrupted) {
                exchange.cancel(true);
                client.shutdownNow();
                Thread.currentThread().interrupt();
                return Response.UNKNOWN;
            }
        } catch (IOException | URISyntaxException | ExecutionException | RuntimeException failure) {
            return Response.UNKNOWN;
        }
    }

    private static long remaining(ShutdownDeadline attempt, ShutdownDeadline shutdown) {
        return shutdown == null ? attempt.remainingNanos() : Math.min(attempt.remainingNanos(), shutdown.remainingNanos());
    }

    void shutdown() { worker.shutdown(); }
}
