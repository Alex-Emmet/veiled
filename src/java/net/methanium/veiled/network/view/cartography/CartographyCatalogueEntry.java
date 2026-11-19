package net.methanium.veiled.network.view.cartography;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


public record CartographyCatalogueEntry(String id, String mapId, String displayName, CartographyDocumentKey document,
        boolean packageAvailable, boolean compatible, boolean selected, boolean maySelect,
        net.methanium.veiled.hosting.catalogue.release.MapFamilyKey family, String versionLabel, long publicationSequence, boolean preferred) {
    public CartographyCatalogueEntry(String id,String mapId,String displayName,CartographyDocumentKey document,
            boolean packageAvailable,boolean compatible,boolean selected,boolean maySelect) {
        this(id,mapId,displayName,document,packageAvailable,compatible,selected,maySelect,null,"",0,false);
    }
    public CartographyCatalogueEntry {
        if(id==null || id.isBlank() || id.length()>256 || mapId==null || mapId.length()>128
                || displayName==null || displayName.isBlank() || displayName.length()>128
                || versionLabel==null || versionLabel.length()>128 || publicationSequence<0
                || family!=null && (!family.mapId().equals(mapId) || publicationSequence==0 || versionLabel.isBlank())
                || versionLabel.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid cartography catalogue entry");
    }
    public CartographyCatalogueEntry capabilities(boolean selected,boolean maySelect) {
        return new CartographyCatalogueEntry(id,mapId,displayName,document,packageAvailable,compatible,selected,maySelect,
            family,versionLabel,publicationSequence,preferred);
    }
}
