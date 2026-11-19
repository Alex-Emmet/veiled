package net.methanium.veiled.client.screen.cartography.viewer;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.network.view.cartography.CartographyCatalogueEntry;
import org.junit.jupiter.api.Test;

class CartographyCatalogueModelTest {
    private final MapFamilyKey family=new MapFamilyKey(UUID.randomUUID(),"publisher","map");
    private CartographyCatalogueEntry entry(String id,long sequence,boolean selected,boolean preferred) {
        return new CartographyCatalogueEntry(id,"map","Map",null,true,true,selected,false,family,"Version "+sequence,sequence,preferred);
    }
    @Test void roomSelectionWinsOverNewerPreferredVersionUntilExplicitPreviewChoice() {
        var model=new CartographyCatalogueModel();
        var pinned=entry("old",1,true,false);var newest=entry("new",2,false,true);
        model.update(List.of(newest,pinned));
        assertEquals(List.of(pinned),model.rows(""));
        model.nextVersion(pinned);
        assertEquals(List.of(newest),model.rows("map"));
        model.update(List.of(pinned));
        assertEquals(List.of(pinned),model.rows(""));
    }
    @Test void unmatchedLocalEntriesRemainSeparate() {
        var model=new CartographyCatalogueModel();
        var local=new CartographyCatalogueEntry("local","map","Map",null,true,true,false,false);
        model.update(List.of(entry("remote",1,false,true),local));
        assertEquals(2,model.rows("").size());
        assertTrue(model.rows("absent").isEmpty());
    }
}
