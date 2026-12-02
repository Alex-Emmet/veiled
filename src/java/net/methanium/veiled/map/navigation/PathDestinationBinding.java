package net.methanium.veiled.map.navigation;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record PathDestinationBinding(DestinationKey destination, List<UUID> pointIds, UUID objectId) {
    public PathDestinationBinding(DestinationKey destination, List<UUID> pointIds) {
        this(destination, pointIds, null);
    }

    public String identity() {
        return objectId == null ? destination.digest() : objectId.toString();
    }

    public PathDestinationBinding {
        Objects.requireNonNull(destination);
        pointIds = List.copyOf(pointIds);
        if (new HashSet<>(pointIds).size() != pointIds.size()) {
            throw new IllegalArgumentException("An explicit destination binding requires unique approach points");
        }
        pointIds = pointIds.stream().sorted().toList();
    }
}
