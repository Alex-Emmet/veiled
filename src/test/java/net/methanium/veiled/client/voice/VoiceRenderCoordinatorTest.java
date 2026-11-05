package net.methanium.veiled.client.voice;

import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VoiceRenderCoordinatorTest {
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
