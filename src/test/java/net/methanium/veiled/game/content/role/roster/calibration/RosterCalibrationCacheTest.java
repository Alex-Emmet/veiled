package net.methanium.veiled.game.content.role.roster.calibration;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.game.content.ContentCatalog;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RosterCalibrationCacheTest {
    @Test void cacheBoundsEntriesAndRejectsDifferentOrClosedOwners() {
        var content = new ContentCatalog(Map.of(), Map.of(), Map.of());
        var cache = new RosterCalibrationCache(content, 1);
        var calls = new AtomicInteger();
        java.util.function.Supplier<RosterCalibrationCache.Calibration> compute = () -> {
            calls.incrementAndGet(); return new RosterCalibrationCache.Calibration(Map.of("role", 0.0), null);
        };
        var first = cache.getOrCompute(content, "a", compute);
        assertSame(first, cache.getOrCompute(content, "a", compute));
        cache.getOrCompute(content, "b", compute);
        assertNotSame(first, cache.getOrCompute(content, "a", compute));
        assertEquals(3, calls.get());
        assertThrows(IllegalArgumentException.class, () -> cache.getOrCompute(new ContentCatalog(Map.of(), Map.of(), Map.of()), "a", compute));
        cache.close();
        assertThrows(IllegalStateException.class, () -> cache.getOrCompute(content, "a", compute));
    }

    @Test void unspecifiedPredicateIdentityBypassesReuse() {
        var first = new RosterSamplingRules(roster -> true);
        assertEquals("", first.cacheKey());
        assertFalse(RosterSamplingRules.unrestricted().cacheKey().isEmpty());
    }
}
