package net.methanium.veiled.client.voice.geometry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.client.performance.WorkSlice;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static net.methanium.veiled.client.voice.geometry.VoiceVisibilityChecks.Visibility.*;
import static org.junit.jupiter.api.Assertions.*;

class VoiceVisibilityChecksTest {
    @Test void rotatesAfterEverySegmentAndPinsAnUnfinishedRayAcrossMovement() {
        var checks = new VoiceVisibilityChecks();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var near = Vec3.ZERO;
        var far = new Vec3(2, 0, 0);
        var moved = new Vec3(3, 0, 0);
        checks.observe(first, far, near, 1, 7);
        checks.observe(second, near, near, 1, 8);
        var clock = new AtomicLong();
        var starts = new ArrayList<Vec3>();
        VoiceVisibilityChecks.SegmentProbe probe = (from, to) -> {
            starts.add(from);
            clock.incrementAndGet();
            return true;
        };
        checks.advance(new WorkSlice(4, 1, clock::get), probe);
        checks.observe(first, moved, near, 2, 7);
        checks.advance(new WorkSlice(1, 10, clock::get), probe);
        assertEquals(CLEAR, checks.current(second, near, near, 8));
        checks.advance(new WorkSlice(3, 10, clock::get), probe);

        assertEquals(List.of(far, near, new Vec3(1.5, 0, 0), new Vec3(1, 0, 0), new Vec3(.5, 0, 0)), starts);
        assertEquals(PENDING, checks.current(first, moved, near, 7));
        assertEquals(CLEAR, checks.current(first, far, near, 7));
        assertEquals(PENDING, checks.current(first, far, near, 9));
        assertEquals(1, checks.observedNanos(first));
    }

    @Test void tracksDependenciesForBothPendingAndCompletedRays() {
        var checks = new VoiceVisibilityChecks();
        UUID speaker = UUID.randomUUID();
        var source = new Vec3(15, 0, 0);
        var listener = new Vec3(14, 0, 0);
        var neighbor = new BlockPos(16, 0, 0);
        checks.observe(speaker, source, listener, 1, 1);
        assertTrue(checks.contains(speaker, neighbor));
        assertTrue(checks.overlapsChunk(speaker, 1, 0));
        assertFalse(checks.contains(speaker, new BlockPos(16, 0, 2)));

        checks.invalidate(speaker);
        checks.advance(new WorkSlice(2, 1, () -> 0), (from, to) -> fail("A fenced ray probed again"));
        checks.observe(speaker, source, listener, 2, 2);
        checks.advance(new WorkSlice(2, 1, () -> 0), (from, to) -> true);
        assertEquals(CLEAR, checks.current(speaker, source, listener, 2));
        assertTrue(checks.contains(speaker, neighbor));
        checks.clear();
        assertEquals(PENDING, checks.current(speaker, source, listener, 2));
    }
}
