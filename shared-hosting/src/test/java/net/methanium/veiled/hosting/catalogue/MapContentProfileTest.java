package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.release.MapContentProfile;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapContentProfileTest {
    private final Map<String,String> entries=Map.of("block/minecraft:stone","","block/decor:chair","facing=east,north,south,west");
    private final Map<String,String> providers=Map.of("minecraft","minecraft:26.3","decor","decor:1");

    @Test void unrelatedInstalledModsDoNotChangeContentCompatibility() {
        String original=MapContentProfile.fingerprint(entries,providers,Map.of());
        var withClientMods=new HashMap<>(providers);
        withClientMods.put("renderer","renderer:2");
        withClientMods.put("editor","editor:3");
        assertEquals(original,MapContentProfile.fingerprint(entries,withClientMods,Map.of()));
        withClientMods.put("renderer","renderer:4");
        assertEquals(original,MapContentProfile.fingerprint(entries,withClientMods,Map.of()));
    }

    @Test void contentProviderVersionsAndStateSerializationRemainRequired() {
        String original=MapContentProfile.fingerprint(entries,providers,Map.of());
        var changedProvider=new HashMap<>(providers); changedProvider.put("decor","decor:2");
        assertNotEquals(original,MapContentProfile.fingerprint(entries,changedProvider,Map.of()));
        var changedStates=new HashMap<>(entries); changedStates.put("block/decor:chair","facing=east,north,south,west;waterlogged=false,true");
        assertNotEquals(original,MapContentProfile.fingerprint(changedStates,providers,Map.of()));
        var missingContent=new HashMap<>(entries); missingContent.remove("block/decor:chair");
        assertNotEquals(original,MapContentProfile.fingerprint(missingContent,providers,Map.of()));
    }

    @Test void behavioralContractsCoverModsWithoutRegistryEntries() {
        String original=MapContentProfile.fingerprint(entries,providers,Map.of());
        String changed=MapContentProfile.fingerprint(entries,providers,Map.of("physics","collision-v2"));
        assertNotEquals(original,changed);
        assertNotEquals(changed,MapContentProfile.fingerprint(entries,providers,Map.of("physics","collision-v3")));
    }

    @Test void registryIterationOrderDoesNotChangeProfileAndUnknownOwnersFailClosed() {
        var reordered=new LinkedHashMap<String,String>();
        entries.entrySet().stream().sorted(Map.Entry.<String,String>comparingByKey().reversed()).forEach(entry -> reordered.put(entry.getKey(),entry.getValue()));
        assertEquals(MapContentProfile.fingerprint(entries,providers,Map.of()),MapContentProfile.fingerprint(reordered,providers,Map.of()));
        assertThrows(IllegalArgumentException.class,() -> MapContentProfile.fingerprint(entries,Map.of("minecraft","minecraft:26.3"),Map.of()));
    }
}
