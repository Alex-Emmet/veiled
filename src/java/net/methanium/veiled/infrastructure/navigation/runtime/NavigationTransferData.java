package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


/** Immutable, already encoded data. Fragment copying bounds packet ownership and allocations. */
public final class NavigationTransferData {
    public static final int FRAGMENT_BYTES = 16384;
    private final byte[] encoded;
    private final String hash;
    private final NavigationGraph graph;
    private final java.util.function.Supplier<? extends AutoCloseable> ownership;
    private NavigationTransferData(NavigationTransferData source, java.util.function.Supplier<? extends AutoCloseable> ownership) {
        graph = source.graph; encoded = source.encoded; hash = source.hash; this.ownership = ownership;
    }
    public NavigationTransferData withOwnership(java.util.function.Supplier<? extends AutoCloseable> ownership) {
        return new NavigationTransferData(this, ownership);
    }
    public AutoCloseable retain() { return ownership.get(); }
    public NavigationTransferData(LoadedNavigationArtifact artifact) {
        ownership = () -> () -> {};
        graph = artifact.graph(); encoded = artifact.encoded(); hash = artifact.hash();
    }
    public NavigationGraph graph() { return graph; }
    public int length() { return encoded.length; }
    public String hash() { return hash; }
    public int fragments() { return (encoded.length + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES; }
    public int fragmentLength(int index) {
        if (index < 0 || index >= fragments()) throw new IllegalArgumentException("Invalid fragment index");
        return Math.min(FRAGMENT_BYTES, encoded.length - index * FRAGMENT_BYTES);
    }
    public byte[] fragment(int index) {
        if (index < 0 || index >= fragments()) throw new IllegalArgumentException("Invalid fragment index");
        return java.util.Arrays.copyOfRange(encoded, index * FRAGMENT_BYTES, Math.min(encoded.length, (index + 1) * FRAGMENT_BYTES));
    }
}
