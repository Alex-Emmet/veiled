package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapFamilyTest {
    private final MapFamilyKey key=new MapFamilyKey(UUID.randomUUID(),"publisher","map");
    private final MapCompatibility compatibility=new MapCompatibility("26.3",8,10,2,"player-v5","build","registries",List.of("minecraft:overworld"));
    private IndexedMapRelease release(String hash,long sequence,boolean preferred) {
        var selection=new InstalledMapSelection(hash.repeat(64),"map",1,"world",1);
        return new IndexedMapRelease(new MapRelease(hash.repeat(64),"Map","",4,selection,100,compatibility,null),"Version "+sequence,sequence,preferred,1000);
    }
    @Test void roundTripsVersionedMetadataWithoutChangingImmutableReleases() throws Exception {
        var first=release("a",1,false);var second=release("b",2,true);
        var family=new MapFamily(key,"Renamed map",List.of(first,second));
        assertEquals(List.of(second,first),family.releases());
        assertEquals(List.of(family),MapFamilyJson.decode(MapFamilyJson.encode(List.of(family))));
        assertEquals("Map",family.releases().getFirst().release().displayName());
    }
    @Test void rejectsAmbiguousOrderPreferenceAndIdentity() {
        assertThrows(IllegalArgumentException.class,() -> new MapFamily(key,"Map",List.of(release("a",1,false),release("b",1,false))));
        assertThrows(IllegalArgumentException.class,() -> new MapFamily(key,"Map",List.of(release("a",1,true),release("b",2,true))));
        assertThrows(IllegalArgumentException.class,() -> new MapFamily(key,"Map",List.of(release("a",1,false),release("a",2,false))));
        assertThrows(IllegalArgumentException.class,() -> new MapFamily(new MapFamilyKey(key.catalogueId(),key.publisherId(),"foreign"),"Map",List.of(release("a",1,false))));
    }
}
