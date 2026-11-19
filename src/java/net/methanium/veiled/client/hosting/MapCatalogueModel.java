package net.methanium.veiled.client.hosting;

import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.util.*;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.*;

/** Recommendations never send selection commands or replace a room's pinned source. */
public final class MapCatalogueModel {
    private List<MapFamily> families = List.of();
    private List<MapRelease> unindexed = List.of();
    private final Map<MapFamilyKey, String> chosen = new HashMap<>();
    public void update(List<MapFamily> remote, List<MapRelease> local) {
        unindexed=local.stream().filter(release -> remote.stream().flatMap(f -> f.releases().stream()).noneMatch(v -> v.release().equals(release))).toList();
        families = List.copyOf(remote);
        chosen.keySet().retainAll(families.stream().map(MapFamily::key).toList());
    }
    public List<MapRelease> rows() {
        return java.util.stream.Stream.concat(families.stream().map(f -> f.releases().stream().filter(v -> v.release().releaseId().equals(chosen.get(f.key()))).findFirst()
            .or(() -> recommended(f)).orElse(f.releases().getFirst()).release()),unindexed.stream()).toList();
    }
    public static Optional<IndexedMapRelease> recommended(MapFamily family) {
        return family.releases().stream().filter(v -> v.release().compatibility().equals(HostCompatibility.current(v.release().compatibility().requiredStemIds())))
            .max(Comparator.comparing(IndexedMapRelease::preferred).thenComparingLong(IndexedMapRelease::publicationSequence));
    }
    public MapFamily family(MapRelease release) {
        return families.stream().filter(f -> f.releases().stream().anyMatch(v -> v.release().equals(release))).findFirst().orElse(null);
    }
    public void choose(MapFamily family, MapRelease release) {
        if (family.releases().stream().noneMatch(v -> v.release().equals(release))) throw new IllegalArgumentException("Foreign release");
        chosen.put(family.key(),release.releaseId());
    }
    public String label(MapRelease release) {
        var family=family(release);
        return family==null?"Local "+release.releaseId().substring(0,Math.min(8,release.releaseId().length()))
            : family.releases().stream().filter(v -> v.release().equals(release)).findFirst().orElseThrow().versionLabel();
    }
}
