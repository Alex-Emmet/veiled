package net.methanium.veiled.server.spatial;

import java.util.Objects;
import net.methanium.veiled.server.lobby.LobbyAvailability;
import net.minecraft.server.level.ServerPlayer;

public record ParticipantPlacement(ServerPlayer player, LobbyAvailability.Destination destination,
        long preparationGeneration, State state) {
    public enum State { PENDING, PLACED }

    public ParticipantPlacement {
        Objects.requireNonNull(player);
        Objects.requireNonNull(destination);
        Objects.requireNonNull(state);
        if (preparationGeneration < 0) throw new IllegalArgumentException("Negative preparation generation");
    }
}
