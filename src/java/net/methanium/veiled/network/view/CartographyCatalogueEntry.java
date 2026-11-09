package net.methanium.veiled.network.view;

public record CartographyCatalogueEntry(String id, String mapId, String displayName, CartographyDocumentKey document,
        boolean packageAvailable, boolean compatible, boolean selected, boolean maySelect,
        net.methanium.veiled.hosting.catalogue.MapFamilyKey family, String versionLabel, long publicationSequence, boolean preferred) {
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
