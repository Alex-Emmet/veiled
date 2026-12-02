package net.methanium.veiled.server.lobby.content;

import net.minecraft.nbt.Tag;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

public interface LobbyContentProvider {
    String ENTRYPOINT = "veiled:map-content";

    Map<String, Set<String>> registryEntries();

    default Map<String, EmbeddedDataReader> embeddedData() { return Map.of(); }

    @FunctionalInterface
    interface EmbeddedDataReader {
        // Readers run on an I/O worker and must use only the supplied payload and reference collector.
        void scan(Tag data, References references) throws IOException;
    }

    @FunctionalInterface
    interface References {
        void require(String registry, String id) throws IOException;
    }
}
