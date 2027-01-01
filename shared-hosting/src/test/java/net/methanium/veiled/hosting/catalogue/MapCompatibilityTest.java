package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapCompatibilityTest {
    @Test
    void runtimePreparationIsNegotiatedIndependentlyAndLegacyJsonKeepsItsShape() throws Exception {
        var stems = List.of("minecraft:overworld");
        var legacy = new MapCompatibility("26.3", 9, 6, 3, "movement-v1", "build", "content", stems);
        var preparation = new MapCompatibility("26.3", 9, 6, 3, "movement-v1", "build", "content", stems, 1);
        assertTrue(legacy.canLoadOn(preparation));
        assertFalse(preparation.canLoadOn(legacy));
        assertEquals(List.of(new MapCompatibility.Mismatch("runtime_preparation", "1", "absent")), preparation.mismatches(legacy));
        assertEquals(1, preparation.withAcousticFormat(7).withNavigationFormat(4).runtimePreparationFormat());

        var legacyJson = StrictJson.GSON.toJsonTree(legacy).getAsJsonObject();
        assertFalse(legacyJson.has("runtimePreparationFormat"));
        assertEquals(legacy, StrictJson.decode(legacyJson, MapCompatibility.class));
        var preparationJson = StrictJson.GSON.toJsonTree(preparation).getAsJsonObject();
        assertEquals(preparation, StrictJson.decode(preparationJson, MapCompatibility.class));
        preparationJson.addProperty("runtimePreparationFormat", "1");
        assertThrows(java.io.IOException.class, () -> StrictJson.decode(preparationJson, MapCompatibility.class));
    }

    @Test
    void navigationOnlyLoadsOnItsOwnFormatAndMovement() {
        var current = new MapCompatibility("26.3", 12, 12, MapCompatibility.DIRECTION_MAP_NAVIGATION_FORMAT,
            MapCompatibility.DIRECTION_MAP_MOVEMENT_PROFILE, "build", "content", List.of("minecraft:overworld"));
        var older = current.withNavigationFormat(MapCompatibility.DIRECTION_MAP_NAVIGATION_FORMAT - 1);
        var otherMovement = new MapCompatibility("26.3", 12, 12, MapCompatibility.DIRECTION_MAP_NAVIGATION_FORMAT,
            "movement-v1", "build", "content", List.of("minecraft:overworld"));

        assertTrue(current.canLoadOn(current));
        assertFalse(older.canLoadOn(current));
        assertFalse(current.canLoadOn(older));
        assertEquals(List.of("navigation"), older.mismatches(current).stream().map(MapCompatibility.Mismatch::category).toList());
        assertEquals(List.of("movement"), otherMovement.mismatches(current).stream().map(MapCompatibility.Mismatch::category).toList());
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
