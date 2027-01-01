package net.methanium.veiled.network.view.cartography;

import net.methanium.veiled.map.navigation.PathNetworkDefinition;

public record PathSourceRef(long revision, long points, long links, long bindings, long repositoryRevision, long publishedRevision) {
    public static final PathSourceRef EMPTY = new PathSourceRef(0, 0, 0, 0);

    public PathSourceRef {
        if (revision < 0 || points < 0 || links < 0 || bindings < 0 || repositoryRevision < -1 || publishedRevision < -1)
            throw new IllegalArgumentException("Negative path source metadata");
    }

    public PathSourceRef(long revision, long points, long links, long bindings) {
        this(revision, points, links, bindings, -1, -1);
    }

    public PathSourceRef(long revision, PathNetworkDefinition paths) {
        this(revision, paths.points().size(), paths.links().size(), paths.destinationBindings().size());
    }

    public boolean windowed() { return repositoryRevision >= 0; }

    /** Publishing advances only the published revision, so it doesn't make this another source. */
    public boolean sameSource(PathSourceRef other) {
        return revision == other.revision && points == other.points && links == other.links && bindings == other.bindings
            && repositoryRevision == other.repositoryRevision;
    }

    public boolean empty() { return !windowed() && points == 0 && links == 0 && bindings == 0; }

    public boolean matches(PathNetworkDefinition source) {
        return points == source.points().size() && links == source.links().size() && bindings == source.destinationBindings().size();
    }
}
