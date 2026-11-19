package net.methanium.veiled.hosting.catalogue.release;

import java.util.*;

public record MapFamily(MapFamilyKey key, String displayName, List<IndexedMapRelease> releases) {
    public MapFamily {
        Objects.requireNonNull(key);
        if (displayName == null || displayName.isBlank() || displayName.length() > 128
                || displayName.codePoints().anyMatch(Character::isISOControl) || releases.isEmpty() || releases.size() > 1024)
            throw new IllegalArgumentException("Invalid map family");
        var ids = new HashSet<String>();
        var archives = new HashSet<String>();
        var sequences = new HashSet<Long>();
        var preferred = new HashSet<MapCompatibility>();
        for (var indexed : releases) {
            var release = indexed.release();
            if (!release.selection().mapId().equals(key.mapId()) || !ids.add(release.releaseId())
                    || !archives.add(release.selection().archiveSha256()) || !sequences.add(indexed.publicationSequence())
                    || indexed.preferred() && !preferred.add(release.compatibility()))
                throw new IllegalArgumentException("Conflicting family release");
        }
        releases = releases.stream().sorted(Comparator.comparingLong(IndexedMapRelease::publicationSequence).reversed()).toList();
    }
}
