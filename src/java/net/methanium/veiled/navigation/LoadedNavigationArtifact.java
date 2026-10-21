package net.methanium.veiled.navigation;

/** Validated file content. Neither callers nor packets can mutate the retained bytes. */
public record LoadedNavigationArtifact(NavigationGraph graph, byte[] encoded, String hash) {
    public LoadedNavigationArtifact { encoded = encoded.clone(); }
    @Override public byte[] encoded() { return encoded.clone(); }
}
