package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationSettings;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import org.junit.jupiter.api.Test;

class ClientNavigationSettingsTest {
    @Test void onlyAdoptsTheLatestSuccessfulLoad() throws Exception {
        var calls = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var failures = new ArrayList<Throwable>();
        var loaded = new NavigationSettings(96, 24, 5_000, 10, 40, 20);
        try (var worker = new WorldIoExecutor()) {
            var settings = new ClientNavigationSettings(worker, () -> {
                return switch (calls.incrementAndGet()) {
                    case 1 -> {
                        entered.countDown();
                        assertTrue(release.await(5, TimeUnit.SECONDS));
                        yield new NavigationSettings(96, 24, 4_000, 10, 40, 15);
                    }
                    case 2 -> loaded;
                    default -> throw new IOException("Malformed settings");
                };
            }, () -> {}, failures::add);

            assertEquals(NavigationSettings.defaults(), settings.current());
            settings.requestReload();
            settings.tick();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            settings.requestReload();
            release.countDown();
            assertEquals(NavigationSettings.defaults(), settle(worker, settings));
            assertSame(loaded, settle(worker, settings));
            assertSame(loaded, settings.current());
            assertEquals(2, calls.get());

            settings.requestReload();
            settings.tick();
            assertSame(loaded, settle(worker, settings));
            assertEquals("Malformed settings", failures.getFirst().getMessage());
        }
    }

    @Test void workerRejectionAndShutdownLeaveTheAcceptedSnapshotIntact() throws Exception {
        var failures = new ArrayList<Throwable>();
        var calls = new AtomicInteger();
        try (var worker = new WorldIoExecutor()) {
            worker.drain().get(5, TimeUnit.SECONDS);
            var settings = new ClientNavigationSettings(worker, () -> {
                calls.incrementAndGet();
                return new NavigationSettings(96, 24, 5_000, 10, 40, 20);
            }, () -> {}, failures::add);
            settings.requestReload();
            settings.tick();
            settings.tick();
            assertEquals(1, failures.size());
            settings.stop();
            settings.requestReload();
            settings.tick();
            assertEquals(1, failures.size());
            assertEquals(0, calls.get());
            assertEquals(NavigationSettings.defaults(), settings.current());
        }
    }

    private static NavigationSettings settle(WorldIoExecutor worker, ClientNavigationSettings settings) throws Exception {
        worker.submit(() -> null).workerFinished().get(5, TimeUnit.SECONDS);
        settings.tick();
        return settings.current();
    }
}
