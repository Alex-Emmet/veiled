package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.spatial.navigation.NavigationTransferAddress;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ClientNavigationTransferBudgetTest {
    private final WorldIoExecutor worker = new WorldIoExecutor("Navigation-Budget-Test", 1);
    private final NavigationManifestPayload manifest = new NavigationManifestPayload(UUID.randomUUID(), "minecraft:overworld", 1,
        "a".repeat(64), 1, 1);
    private final List<NavigationGraphRequestPayload> sent = new ArrayList<>();
    private final ClientNavigationTransferBudget budget = new ClientNavigationTransferBudget();

    @AfterEach void close() { worker.close(); }

    private ClientNavigationDownloads<Long, Object> downloads() {
        return new ClientNavigationDownloads<>(manifest, new NavigationAccounting(), worker, budget, sent::add,
            PerformanceStage.NAVIGATION_ROAD_PAGE, PerformanceCounter.NAVIGATION_ROAD_PAGE_REQUESTS, NavigationTransferAddress::new,
            (key, bytes, checkpoint) -> key, ignored -> {}, () -> {});
    }

    private static LinkedHashSet<Long> keys(long first, long count) {
        var keys = new LinkedHashSet<Long>();
        LongStream.range(first, first + count).forEach(keys::add);
        return keys;
    }

    private long attemptOf(long page) {
        return sent.reversed().stream().filter(request -> request.page() == page).findFirst().orElseThrow().address().attempt();
    }

    @Test void prefetchBurstLeavesRoomForABlockingRequestFromTheOtherTransferKind() {
        var roads = downloads();
        var physical = downloads();

        roads.request(keys(0, 20), false, 0, ignored -> false, (key, failure) -> fail(failure));
        int prefetched = sent.size();
        assertEquals(ClientNavigationTransferBudget.MAX_IN_FLIGHT - ClientNavigationTransferBudget.BLOCKING_RESERVE, prefetched);

        physical.request(keys(100, 3), true, 0, ignored -> false, (key, failure) -> fail(failure));
        assertEquals(prefetched + 1, sent.size(), "Only the awaited key may use the blocking reserve");
        assertEquals(100, sent.getLast().page());
        assertTrue(sent.size() <= NavigationGraphRequestPayload.MAX_IN_FLIGHT);
        assertTrue(sent.size() <= NavigationGraphRequestPayload.ADMISSION_BURST);
    }

    @Test void sustainedRequestsStayWithinTheServerAdmissionRate() {
        var roads = downloads();
        var physical = downloads();
        int[] perTick = new int[60];
        for (int tick = 0; tick < perTick.length; tick++) {
            int before = sent.size();
            roads.request(keys(tick * 10L, 10), tick % 2 == 0, tick, ignored -> false, (key, failure) -> fail(failure));
            physical.request(keys(10_000 + tick * 10L, 10), tick % 2 == 1, tick, ignored -> false, (key, failure) -> fail(failure));
            perTick[tick] = sent.size() - before;
            if (tick % 3 == 0) {
                roads.cancelRequests();
                physical.cancelRequests();
            }
        }

        // Replay the sends against the server's bucket, delivering every two client ticks in one server tick.
        int burst = NavigationGraphRequestPayload.ADMISSION_BURST, refill = NavigationGraphRequestPayload.ADMISSION_REFILL;
        int remaining = burst;
        for (int tick = 0; tick < perTick.length; tick += 2) {
            if (tick > 0) remaining = Math.min(burst, remaining + refill);
            remaining -= perTick[tick] + (tick + 1 < perTick.length ? perTick[tick + 1] : 0);
            assertTrue(remaining >= 0, "server tick " + tick / 2);
        }
        assertTrue(sent.size() > perTick.length, "Pacing must still make progress");
    }

    @Test void refusedBlockingRequestRetriesAfterAShortBackoff() {
        var roads = downloads();
        roads.request(keys(7, 1), true, 0, ignored -> false, (key, failure) -> fail(failure));
        long attempt = attemptOf(7);

        roads.refused(7L, attempt, 1);
        roads.tick(1 + ClientNavigationDownloads.REFUSAL_RETRY_TICKS - 1, (key, value) -> {}, (key, failure) -> fail(failure));
        assertEquals(1, sent.size());
        roads.tick(1 + ClientNavigationDownloads.REFUSAL_RETRY_TICKS, (key, value) -> {}, (key, failure) -> fail(failure));
        assertEquals(2, sent.size());
        assertNotEquals(attempt, attemptOf(7));
        assertTrue(ClientNavigationDownloads.REFUSAL_RETRY_TICKS < ClientNavigationDownloads.RETRY_COOLDOWN_TICKS);

        // Refusals never spend the three transfer attempts.
        int tick = 10;
        for (int refusal = 0; refusal < 6; refusal++) {
            roads.refused(7L, attemptOf(7), tick);
            tick += 64;
            roads.tick(tick, (key, value) -> {}, (key, failure) -> fail(failure));
        }
        assertEquals(8, sent.size());
        assertTrue(roads.pending(key -> key == 7L));
    }

    @Test void refusedPrefetchYieldsItsSlot() {
        var roads = downloads();
        roads.request(keys(0, 3), false, 0, ignored -> false, (key, failure) -> fail(failure));
        assertEquals(3, budget.inFlight());

        roads.refused(1L, attemptOf(1), 1);
        assertEquals(2, budget.inFlight());
        assertFalse(roads.pending(key -> key == 1L));
        roads.tick(500, (key, value) -> {}, (key, failure) -> {});
        assertEquals(1, sent.stream().filter(request -> request.page() == 1).count(), "A yielded prefetch is not resent");

        roads.cancelRequests();
        assertEquals(0, budget.inFlight());
    }

    @Test void awaitedKeyPromotesAnOutstandingPrefetch() {
        var roads = downloads();
        roads.request(keys(4, 1), false, 0, ignored -> false, (key, failure) -> fail(failure));
        roads.request(keys(4, 1), true, 0, ignored -> false, (key, failure) -> fail(failure));
        assertEquals(1, sent.size());

        roads.refused(4L, attemptOf(4), 1);
        assertTrue(roads.pending(key -> key == 4L), "A promoted request keeps its slot and retries");
    }
}
