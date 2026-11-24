package net.methanium.veiled.network.view.cartography;

import net.methanium.veiled.map.navigation.PathNetworkDefinition;

public record PathSourceRef(long revision, long points, long links, long bindings) {
    public static final PathSourceRef EMPTY = new PathSourceRef(0, 0, 0, 0);

    public PathSourceRef {
        if (revision < 0 || points < 0 || links < 0 || bindings < 0)
            throw new IllegalArgumentException("Negative path source metadata");
    }

    public PathSourceRef(long revision, PathNetworkDefinition paths) {
        this(revision, paths.points().size(), paths.links().size(), paths.destinationBindings().size());
    }

    public boolean empty() { return points == 0 && links == 0 && bindings == 0; }

    public boolean matches(PathNetworkDefinition source) {
        return points == source.points().size() && links == source.links().size() && bindings == source.destinationBindings().size();
    }
}
