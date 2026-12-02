package net.methanium.veiled.map.spatial;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public record SpatialMetadata(List<NamedLocation> locations, List<TriggerVolume> triggerVolumes) {
    public static final int MAX_ENTRIES = 256;
    public static final int MAX_ID_LENGTH = 80;
    public static final SpatialMetadata EMPTY = new SpatialMetadata(List.of(), List.of());

    public SpatialMetadata {
        locations = List.copyOf(Objects.requireNonNull(locations));
        triggerVolumes = List.copyOf(Objects.requireNonNull(triggerVolumes));
        if (locations.size() > MAX_ENTRIES || triggerVolumes.size() > MAX_ENTRIES) throw new IllegalArgumentException("Too many spatial entries");
        requireUnique(locations.stream().map(NamedLocation::id).toList());
        requireUnique(triggerVolumes.stream().map(TriggerVolume::id).toList());
    }

    public static void requireId(String id) {
        if (id == null || id.length() > MAX_ID_LENGTH || !id.matches("[a-z0-9][a-z0-9._-]*")) throw new IllegalArgumentException("Invalid spatial ID");
    }

    private static void requireUnique(List<String> ids) {
        if (new HashSet<>(ids).size() != ids.size()) throw new IllegalArgumentException("Duplicate spatial ID");
    }
}
