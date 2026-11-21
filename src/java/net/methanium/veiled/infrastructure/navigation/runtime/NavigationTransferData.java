package net.methanium.veiled.infrastructure.navigation.runtime;

import java.util.function.Supplier;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.storage.LoadedNavigationArtifact;

public final class NavigationTransferData {
    public static final int FRAGMENT_BYTES = 16384;
    private final LoadedNavigationArtifact artifact;
    private final Supplier<? extends AutoCloseable> ownership;

    public NavigationTransferData(LoadedNavigationArtifact artifact) {
        this(artifact, artifact::retain);
    }

    private NavigationTransferData(LoadedNavigationArtifact artifact, Supplier<? extends AutoCloseable> ownership) {
        this.artifact = artifact;
        this.ownership = ownership;
    }

    public NavigationTransferData withOwnership(Supplier<? extends AutoCloseable> ownership) {
        return new NavigationTransferData(artifact, ownership);
    }

    public AutoCloseable retain() { return ownership.get(); }
    public NavigationGraph graph() { return artifact.graph(); }
    public int length() { return artifact.length(); }
    public String hash() { return artifact.hash(); }
    public int fragments() { return (length() + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES; }

    public int fragmentLength(int index) {
        if (index < 0 || index >= fragments()) throw new IllegalArgumentException("Invalid fragment index");
        return Math.min(FRAGMENT_BYTES, length() - index * FRAGMENT_BYTES);
    }

    public byte[] fragment(int index) {
        return artifact.copy(index * FRAGMENT_BYTES, fragmentLength(index));
    }
}
