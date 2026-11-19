package net.methanium.veiled.network.payload.match;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPresence;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record PlayerPresenceSnapshotPayload(UUID roomEpoch, UUID matchId, Identifier dimension,
        Map<UUID, PlayerPresence> players, ObserverMode localObserverMode, UUID observerSessionId) implements CustomPacketPayload {
    public PlayerPresenceSnapshotPayload {
        java.util.Objects.requireNonNull(roomEpoch);
        if ((localObserverMode == null) != (observerSessionId == null))
            throw new IllegalArgumentException("Observer association must match observer mode");
        if ((matchId == null) != (dimension == null) || matchId == null && localObserverMode != null)
            throw new IllegalArgumentException("Invalid presence match");
        players = Map.copyOf(players);
    }
    public static final Type<PlayerPresenceSnapshotPayload> TYPE = new Type<>(Veiled.id("player_presence"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PlayerPresenceSnapshotPayload> CODEC =
        StreamCodec.of((buffer, value) -> {
            buffer.writeUUID(value.roomEpoch());
            buffer.writeBoolean(value.matchId() != null);
            if (value.matchId() != null) {
                buffer.writeUUID(value.matchId());
                buffer.writeIdentifier(value.dimension());
            }
            buffer.writeVarInt(value.players().size());
            value.players().forEach((id, presence) -> { buffer.writeUUID(id); buffer.writeEnum(presence); });
            buffer.writeBoolean(value.localObserverMode() != null);
            if (value.localObserverMode() != null) {
                buffer.writeEnum(value.localObserverMode());
                buffer.writeUUID(value.observerSessionId());
            }
        }, buffer -> {
            UUID roomEpoch = buffer.readUUID();
            UUID match = null;
            Identifier dimension = null;
            if (buffer.readBoolean()) { match = buffer.readUUID(); dimension = buffer.readIdentifier(); }
            int count = buffer.readVarInt();
            if (count < 0 || count > 4096) throw new IllegalArgumentException("Invalid presence count");
            Map<UUID, PlayerPresence> players = new HashMap<>();
            for (int i = 0; i < count; i++) players.put(buffer.readUUID(), buffer.readEnum(PlayerPresence.class));
            ObserverMode mode = buffer.readBoolean() ? buffer.readEnum(ObserverMode.class) : null;
            UUID association = mode == null ? null : buffer.readUUID();
            if (match == null && mode != null) throw new IllegalArgumentException("Observer without a match");
            return new PlayerPresenceSnapshotPayload(roomEpoch, match, dimension, players, mode, association);
        });
    @Override public Type<PlayerPresenceSnapshotPayload> type() { return TYPE; }
}
