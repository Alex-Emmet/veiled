package net.methanium.veiled.infrastructure.navigation.path;

public sealed interface PathAssetKey permits PathAssetKey.Catalogue, PathAssetKey.ConnectionChunk,
        PathAssetKey.TerminalChunk, RoadAssetKey {
    record Catalogue() implements PathAssetKey {}

    record ConnectionChunk(int connection, int chunk) implements PathAssetKey {
        public ConnectionChunk {
            if (connection < 0 || chunk < 0) throw new IllegalArgumentException("Negative connection chunk index");
        }
    }

    record TerminalChunk(int terminal, int chunk) implements PathAssetKey {
        public TerminalChunk {
            if (terminal < 0 || chunk < 0) throw new IllegalArgumentException("Negative terminal chunk index");
        }
    }
}
