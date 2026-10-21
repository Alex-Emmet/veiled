package net.methanium.veiled.navigation;

/** Immutable, already encoded data. Fragment copying bounds packet ownership and allocations. */
public final class NavigationTransferData {
    public static final int FRAGMENT_BYTES = 16384;
    private final byte[] encoded;
    private final String hash;
    public NavigationTransferData(NavigationGraph graph) throws java.io.IOException {
        encoded = NavigationArtifactCodec.encode(graph);
        hash = NavigationArtifactCodec.hash(encoded);
    }
    public int length() { return encoded.length; }
    public String hash() { return hash; }
    public int fragments() { return (encoded.length + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES; }
    public byte[] fragment(int index) {
        if (index < 0 || index >= fragments()) throw new IllegalArgumentException("Invalid fragment index");
        return java.util.Arrays.copyOfRange(encoded, index * FRAGMENT_BYTES, Math.min(encoded.length, (index + 1) * FRAGMENT_BYTES));
    }
}
