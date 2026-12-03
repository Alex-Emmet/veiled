package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapCompatibilityTest {
    @Test
    void pagedHostsCanReadLegacyNavigation() {
        var stems = List.of("minecraft:overworld");
        var legacy = new MapCompatibility("26.3", 9, 6, 3, "movement-v1", "build", "content", stems);
        var paged = new MapCompatibility("26.3", 9, 6, 4, "movement-v1", "build", "content", stems);

        assertTrue(legacy.canLoadOn(paged));
        assertTrue(legacy.mismatches(paged).isEmpty());
        assertFalse(paged.canLoadOn(legacy));
        assertEquals("navigation", paged.mismatches(legacy).getFirst().category());

        var authored = new MapCompatibility("26.3", 10, 6, 5, "movement-v1", "build", "content", stems);
        assertTrue(paged.canLoadOn(authored));
        assertTrue(legacy.canLoadOn(authored));
        assertTrue(paged.mismatches(authored).isEmpty());
        assertFalse(authored.canLoadOn(paged));
        assertEquals(List.of("map_schema", "navigation"), authored.mismatches(paged).stream()
            .map(MapCompatibility.Mismatch::category).toList());
    }

    @Test void sparseJumpFormatKeepsThePreviousMovementReadable() {
        var stems = List.of("minecraft:overworld");
        var historical = new MapCompatibility("26.3", 12, 12, 12, MapCompatibility.LEGACY_MOVEMENT_PROFILE,
            "build", "content", stems);
        var current = historical.withNavigationFormat(MapCompatibility.SPARSE_JUMP_NAVIGATION_FORMAT);
        var mislabeled = new MapCompatibility("26.3", 12, 12, 12, MapCompatibility.SPARSE_JUMP_MOVEMENT_PROFILE,
            "build", "content", stems);

        assertEquals(MapCompatibility.SPARSE_JUMP_MOVEMENT_PROFILE, current.movementProfile());
        assertTrue(historical.canLoadOn(current));
        assertFalse(current.canLoadOn(historical));
        assertEquals(List.of("movement"), mislabeled.mismatches(current).stream().map(MapCompatibility.Mismatch::category).toList());
    }

    @Test void routedHostReadsPublishedNavigationFormats() {
        var routed = new MapCompatibility("26.3", 10, 6, 7, "movement-v1", "build", "content",
            List.of("minecraft:overworld"));

        for (int version : List.of(3, 4, 5)) {
            var historical = routed.withNavigationFormat(version);
            assertTrue(historical.canLoadOn(routed));
            assertTrue(historical.mismatches(routed).isEmpty());
            assertFalse(routed.canLoadOn(historical));
        }
        assertFalse(routed.withNavigationFormat(6).canLoadOn(routed));
        assertTrue(routed.canLoadOn(routed));

        var sharded = routed.withNavigationFormat(6);
        for (int version : List.of(3, 4, 5, 6, 7)) {
            var published = routed.withNavigationFormat(version);
            assertTrue(published.canLoadOn(sharded));
            assertTrue(published.mismatches(sharded).isEmpty());
        }

        var compiledHints = routed.withNavigationFormat(10);
        for (int version : List.of(8, 9)) {
            var published = routed.withNavigationFormat(version);
            assertTrue(published.canLoadOn(compiledHints));
            assertFalse(compiledHints.canLoadOn(published));
        }

        for (int format : List.of(11, 12)) {
            var physicalHints = routed.withNavigationFormat(format);
            for (int version = 8; version < format; version++) {
                var published = routed.withNavigationFormat(version);
                assertTrue(published.canLoadOn(physicalHints));
                assertTrue(published.mismatches(physicalHints).isEmpty());
                assertFalse(physicalHints.canLoadOn(published));
            }
        }
    }

    @Test
    void hostsWithCartographyArchivesCanReadInlineMapSchemas() {
        var stems = List.of("minecraft:overworld");
        var archived = new MapCompatibility("26.3", 12, 6, 5, "movement-v1", "build", "content", stems);
        for (int version : List.of(9, 10, 11)) {
            var inline = new MapCompatibility("26.3", version, 6, 5, "movement-v1", "build", "content", stems);
            assertTrue(inline.canLoadOn(archived));
            assertFalse(archived.canLoadOn(inline));
            assertEquals("map_schema", archived.mismatches(inline).getFirst().category());
        }
    }

    @Test void distinguishesArtifactContractsFromExactBuildAndModProvenance() {
        var required=new MapCompatibility("26.3",9,4,2,"movement-v1","build-a","mods-a",List.of("minecraft:overworld"));
        var installed=new MapCompatibility("26.3",9,5,2,"movement-v1","build-b","mods-b",List.of("minecraft:overworld"));
        var mismatches=required.mismatches(installed);
        assertEquals(List.of("acoustics","build","legacy_mods"),mismatches.stream().map(MapCompatibility.Mismatch::category).toList());
        assertEquals("4",mismatches.getFirst().required());
        assertEquals("5",mismatches.getFirst().installed());
        assertFalse(mismatches.isEmpty(),"Matching Minecraft and map schema alone cannot establish compatibility");
    }
}
