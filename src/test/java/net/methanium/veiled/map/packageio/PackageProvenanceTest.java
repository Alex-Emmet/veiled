package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.*;
import net.methanium.veiled.hosting.catalogue.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackageProvenanceTest {
    @TempDir Path directory;
    private final MapRelease release=new MapRelease("a".repeat(64),"Map","",4,
        new InstalledMapSelection("a".repeat(64),"map",1,"world",1),100,
        new MapCompatibility("26.3",8,10,3,"player-v5","build","registries",List.of("minecraft:overworld")),null);
    private MapFamily family(String publisher) {
        return new MapFamily(new MapFamilyKey(new UUID(0,1),publisher,"map"),"Map",
            List.of(new IndexedMapRelease(release,"Version 1",1,true,1000)));
    }
    @Test void exactProvenanceIsDurableIdempotentAndDoesNotCreateAReceipt() throws Exception {
        var registry=new InstalledPackageRegistry(directory.resolve("packages"));
        assertNull(registry.provenance(release));
        registry.rememberProvenance(family("publisher"),release);
        registry.rememberProvenance(family("publisher"),release);
        var reopened=new InstalledPackageRegistry(directory.resolve("packages"));
        assertEquals(family("publisher").key(),reopened.provenance(release).family());
        assertTrue(reopened.installed().isEmpty());
        assertThrows(java.io.IOException.class,() -> registry.rememberProvenance(family("other"),release));
        assertEquals(family("publisher").key(),reopened.provenance(release).family());
    }
    @Test void provenanceCannotGuessFamilyFromMapName() {
        assertThrows(IllegalArgumentException.class,() -> new PackageProvenance(1,
            new MapFamilyKey(new UUID(0,1),"publisher","different"),release.selection(),release.releaseId()));
        assertThrows(IllegalArgumentException.class,() -> new PackageProvenance(2,family("publisher").key(),release.selection(),release.releaseId()));
    }
}
