package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.util.UUID;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

interface LobbyCopyInventory {
    UUID saveOwnerId();
    UUID operationId();
    LobbyReleaseIdentity identity();
    Rows rows() throws IOException;

    interface Rows extends AutoCloseable {
        String nextDirectory() throws IOException;
        LobbyCopyPlan.File nextFile() throws IOException;
        @Override void close() throws IOException;
    }
}
