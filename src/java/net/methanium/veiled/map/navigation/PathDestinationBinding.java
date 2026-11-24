package net.methanium.veiled.map.navigation;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record PathDestinationBinding(DestinationKey destination, List<UUID> pointIds) {
    public PathDestinationBinding {
        Objects.requireNonNull(destination);
        pointIds = List.copyOf(pointIds);
        if (pointIds.isEmpty() || new HashSet<>(pointIds).size() != pointIds.size()) {
            throw new IllegalArgumentException("An explicit destination binding requires unique exit points");
        }
        pointIds = pointIds.stream().sorted().toList();
    }
}
