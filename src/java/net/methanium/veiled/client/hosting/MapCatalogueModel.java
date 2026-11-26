package net.methanium.veiled.client.hosting;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

public final class MapCatalogueModel {
    private List<MapFamily> families = List.of();
    private List<MapRelease> local = List.of();
    private Map<String, MapFamilyKey> provenance = Map.of();
    private MapFamily chosen;

    public void update(List<MapFamily> remote, List<MapRelease> local, Map<String, MapFamilyKey> provenance) {
        families = List.copyOf(remote);
        this.local = local;
        this.provenance = provenance;
    }

    public List<MapRelease> rows() {
        var unindexed = local.stream().filter(release -> families.stream().noneMatch(family ->
            shown(family).releases().getFirst().release().equals(release)
                || family.key().equals(provenance.get(release.selection().archiveSha256()))));
        return Stream.concat(families.stream().map(family -> shown(family).releases().getFirst().release()), unindexed).toList();
    }

    private MapFamily shown(MapFamily family) {
        return chosen != null && chosen.key().equals(family.key()) ? chosen : family;
    }

    public MapFamily family(MapRelease release) {
        return families.stream().map(this::shown).filter(family -> family.releases().getFirst().release().equals(release))
            .findFirst().orElse(null);
    }

    public void choose(MapFamily family, IndexedMapRelease release) {
        choose(new MapFamily(family.key(), family.displayName(), List.of(release)));
    }

    void choose(MapFamily family) {
        chosen = family;
    }

    void retainChoice(String selectedId) {
        if (chosen != null && !Objects.equals(chosen.releases().getFirst().release().releaseId(), selectedId)) chosen = null;
    }

    public String label(MapRelease release) {
        var family = family(release);
        return family == null ? "Local " + release.releaseId().substring(0, Math.min(8, release.releaseId().length()))
            : family.releases().getFirst().versionLabel();
    }
}
