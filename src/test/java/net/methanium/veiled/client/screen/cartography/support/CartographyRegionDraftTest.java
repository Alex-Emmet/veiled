package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import org.junit.jupiter.api.Test;

class CartographyRegionDraftTest {
    @Test
    void parsesTextOnlyAfterItCanFormAValidRegion() {
        var values = Map.of(
            "screen.veiled.cartography.region_name", "Village",
            "screen.veiled.cartography.min_x", "0",
            "screen.veiled.cartography.min_y", "-4",
            "screen.veiled.cartography.min_z", "10",
            "screen.veiled.cartography.max_x", "20",
            "screen.veiled.cartography.max_y", "8",
            "screen.veiled.cartography.max_z", "30",
            "screen.veiled.cartography.priority", "2",
            "screen.veiled.cartography.footprint", ""
        );

        var region = CartographyRegionDraft.parse(values).toRegion("region");
        assertEquals("Village", region.name());
        assertEquals(0, region.minX());
        assertEquals(30, region.maxZ());
    }

    @Test
    void invalidBoundsAndFootprintsDoNotBecomeDomainRegions() {
        var values = Map.of(
            "screen.veiled.cartography.region_name", "Village",
            "screen.veiled.cartography.min_x", "20",
            "screen.veiled.cartography.min_y", "0",
            "screen.veiled.cartography.min_z", "10",
            "screen.veiled.cartography.max_x", "0",
            "screen.veiled.cartography.max_y", "8",
            "screen.veiled.cartography.max_z", "30",
            "screen.veiled.cartography.priority", "2",
            "screen.veiled.cartography.footprint", "bad"
        );

        assertThrows(IllegalArgumentException.class, () -> CartographyRegionDraft.parse(values));
    }
}
