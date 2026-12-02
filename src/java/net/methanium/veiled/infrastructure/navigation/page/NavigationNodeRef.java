package net.methanium.veiled.infrastructure.navigation.page;

import java.util.Objects;

public record NavigationNodeRef(NavigationPageId page, long shard, int localId) implements Comparable<NavigationNodeRef> {
    public NavigationNodeRef(NavigationPageId page, int localId) {
        this(page, 0, localId);
    }

    public NavigationNodeRef {
        Objects.requireNonNull(page);
        if (shard < 0 || localId < 0 || localId >= NavigationPage.MAX_NODES)
            throw new IllegalArgumentException("Navigation page local ID out of range");
    }

    @Override public int compareTo(NavigationNodeRef other) {
        int coordinate = page.compareTo(other.page);
        if (coordinate != 0) return coordinate;
        int shardOrder = Long.compare(shard, other.shard);
        return shardOrder != 0 ? shardOrder : Integer.compare(localId, other.localId);
    }
}
