package net.methanium.veiled.network.view.setup.room;

import java.util.Objects;
import java.util.UUID;

/** What every member of a private room may know about its host and selected map. */
public record PrivateRoomView(UUID owner, String ownerName, String mapName, int mapCapacity) {
    public PrivateRoomView {
        Objects.requireNonNull(owner);
        Objects.requireNonNull(ownerName);
        Objects.requireNonNull(mapName);
        if (mapCapacity < 0) throw new IllegalArgumentException("Negative map capacity");
    }
}
