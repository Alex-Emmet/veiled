package net.methanium.veiled.infrastructure.world.preparation;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArtifactResidencyTest {
    @Test void activeAndTransferOwnersSurviveInvalidationAndOptionalEviction() {
        var cache = new ArtifactResidency<String, String>(10);
        var first = cache.admit("editable/map@1", "shared graph and bytes", new ArtifactResidency.Weight(2, 6));
        var transfer = first.retain();
        first.close();
        cache.invalidate("editable/map@1");
        assertNull(cache.acquire("editable/map@1"));
        assertEquals(8, cache.status().activeBytes());
        assertEquals(0, cache.status().optionalBytes());
        transfer.close(); transfer.close();
        assertEquals(0, cache.status().estimatedResidentBytes());
    }

    @Test void largeEntryEvictsSmallOptionalEntriesAndNamespacesRemainSeparate() {
        var cache = new ArtifactResidency<String, String>(10);
        cache.admit("editable/a", "a", new ArtifactResidency.Weight(0, 4)).close();
        cache.admit("package/a", "b", new ArtifactResidency.Weight(0, 4)).close();
        try (var large = cache.admit("editable/large", "large", new ArtifactResidency.Weight(0, 10))) {
            assertEquals(18, cache.status().estimatedResidentBytes());
            assertEquals(10, cache.status().activeBytes());
        }
        assertEquals(10, cache.status().optionalBytes());
        assertNull(cache.acquire("editable/a"));
        assertNull(cache.acquire("package/a"));
    }
}
