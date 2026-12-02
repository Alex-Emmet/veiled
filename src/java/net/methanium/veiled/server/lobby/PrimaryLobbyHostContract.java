package net.methanium.veiled.server.lobby;

import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;

public record PrimaryLobbyHostContract(String adapterContract, MapCompatibility mapCompatibility,
        String primaryStem, int minY, int height) {
    public PrimaryLobbyHostContract {
        Objects.requireNonNull(adapterContract);
        Objects.requireNonNull(mapCompatibility);
        Objects.requireNonNull(primaryStem);
        if (height <= 0) throw new IllegalArgumentException("Invalid primary dimension height");
    }
}
