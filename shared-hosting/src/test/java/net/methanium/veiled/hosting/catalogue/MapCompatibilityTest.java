package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapCompatibilityTest {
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
