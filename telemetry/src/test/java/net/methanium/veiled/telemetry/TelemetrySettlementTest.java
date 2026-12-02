package net.methanium.veiled.telemetry;

import com.sun.net.httpserver.HttpServer;
import io.sentry.*;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TelemetrySettlementTest {
    @TempDir Path root;
    @Test void terminalCleanupFailuresNeverResubmitOrDoubleCount() throws Exception {
        for (int status : new int[] {200, 400}) for (String stage : new String[] {"state", "delete", "force"}) {
            var received = new CountDownLatch(1);
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try { exchange.getRequestBody().readAllBytes(); exchange.sendResponseHeaders(status, -1); }
                finally { exchange.close(); received.countDown(); }
            });
            server.start();
            var options = new SentryOptions();
            var policy = new TelemetryPolicy("https://public@example.invalid/1", "veiled@test", "development", false, TelemetryLimits.defaults());
            try (var transport = new DurableTransport(options,
                    new RequestDetails("http://127.0.0.1:" + server.getAddress().getPort() + "/", Map.of()),
                    root.resolve(status + stage), policy)) {
                transport.send(SentryEnvelope.from(options.getSerializer(), new SentryEvent(), null), new Hint());
                transport.retryOne();
                assertTrue(received.await(2, TimeUnit.SECONDS));
                transport.storageFaults(new DurableTransport.StorageFaults() {
                    @Override public void stateWrite() throws java.io.IOException { if (stage.equals("state")) throw new java.io.IOException("state"); }
                    @Override public void delete(Path path) throws java.io.IOException { if (stage.equals("delete")) throw new java.io.IOException("delete"); }
                    @Override public void directoryForce() throws java.io.IOException { if (stage.equals("force")) throw new java.io.IOException("force"); }
                });
                transport.flush(2000);
                for (int i = 0; i < 5; i++) transport.retryOne();
                var failed = transport.status(0, 0, "", "");
                assertEquals(1, failed.attempted());
                assertEquals(status == 200 ? 1 : 0, failed.accepted());
                assertEquals(status == 400 ? 1 : 0, failed.lost());
                transport.storageFaults(new DurableTransport.StorageFaults() {});
                transport.retryOne();
                var recovered = transport.status(0, 0, "", "");
                assertEquals(0, recovered.pendingItems());
                assertEquals(failed.attempted(), recovered.attempted());
                assertEquals(failed.accepted(), recovered.accepted());
                assertEquals(failed.lost(), recovered.lost());
            } finally { server.stop(0); }
        }
    }
}
