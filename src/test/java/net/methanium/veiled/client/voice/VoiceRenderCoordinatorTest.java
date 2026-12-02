package net.methanium.veiled.client.voice;

import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.client.voice.geometry.VoiceGeometrySnapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VoiceRenderCoordinatorTest {
    @Test void invalidationRejectsANormallyCompletedSolveAndKeepsAnUnrelatedResult() throws Exception {
        var settings = new VoiceSpatialSettings(true, new VoiceDirectionSettings(.55, 1, .8, 1),
            1, 8, 256, 100, .5, 5, .12, .12, 1.5, .3, 0, 4, true);
        var worker = Executors.newSingleThreadExecutor();
        var release = new CountDownLatch(1);
        try (var coordinator = new VoiceRenderCoordinator(new VoiceSpatialState(), settings, worker)) {
            UUID retained = UUID.randomUUID();
            UUID affected = UUID.randomUUID();
            coordinator.reconcileSpeakers(Set.of(retained, affected));
            var remoteScene = new VoiceGeometrySnapshot(0, new BlockPos(48, 0, 0), 2, 1, 1, List.of(List.of(), List.of()), List.of());
            coordinator.submit(retained, new Vec3(48.5, .5, .5), new Vec3(49.5, .5, .5), remoteScene, null, 1, 1);
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            coordinator.acceptCompleted();
            var accepted = coordinator.diagnostics().get(retained);
            assertNotNull(accepted);

            var blocker = worker.submit(() -> release.await(5, TimeUnit.SECONDS));
            var localScene = new VoiceGeometrySnapshot(0, BlockPos.ZERO, 2, 1, 1, List.of(List.of(), List.of()), List.of());
            var detached = coordinator.submit(affected, new Vec3(.5, .5, .5), new Vec3(1.5, .5, .5), localScene, null, 1, 1);
            coordinator.geometryChanged(new BlockPos(-1, 0, 0));
            release.countDown();
            assertTrue(blocker.get(5, TimeUnit.SECONDS));
            assertNotNull(detached.get(5, TimeUnit.SECONDS));
            coordinator.acceptCompleted();
            assertFalse(coordinator.diagnostics().containsKey(affected));
            assertSame(accepted, coordinator.diagnostics().get(retained));
        } finally {
            release.countDown();
        }
    }

    @Test void leastRecentlyScheduledWorkRotatesAcrossAllActiveSpeakers() {
        var speakers = List.of(
            UUID.fromString("00000000-0000-0000-0000-000000000001"),
            UUID.fromString("00000000-0000-0000-0000-000000000002"),
            UUID.fromString("00000000-0000-0000-0000-000000000003"));
        var candidates = new LinkedHashSet<>(speakers);
        var scheduled = new HashMap<UUID, Long>();
        var order = new java.util.ArrayList<UUID>();
        for (long tick = 0; tick < 6; tick++) {
            var next = VoiceRenderCoordinator.leastRecentlyScheduled(candidates, scheduled);
            assertNotNull(next);
            order.add(next);
            scheduled.put(next, tick);
        }
        assertEquals(List.of(speakers.get(0), speakers.get(1), speakers.get(2),
            speakers.get(0), speakers.get(1), speakers.get(2)), order);
    }
}
