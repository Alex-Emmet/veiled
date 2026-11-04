package net.methanium.veiled.network.payload.match;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.PlayerPresence;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record PlayerPresenceSnapshotPayload(UUID matchId, Identifier dimension,
        Map<UUID, PlayerPresence> players, ObserverMode localObserverMode) implements CustomPacketPayload {
    public PlayerPresenceSnapshotPayload { players = Map.copyOf(players); }
    public static final Type<PlayerPresenceSnapshotPayload> TYPE = new Type<>(Veiled.id("player_presence"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PlayerPresenceSnapshotPayload> CODEC =
        StreamCodec.of((buffer, value) -> {
            buffer.writeBoolean(value.matchId() != null);
            if (value.matchId() != null) {
                buffer.writeUUID(value.matchId());
                buffer.writeIdentifier(value.dimension());
            }
            buffer.writeVarInt(value.players().size());
            value.players().forEach((id, presence) -> { buffer.writeUUID(id); buffer.writeEnum(presence); });
            buffer.writeBoolean(value.localObserverMode() != null);
            if (value.localObserverMode() != null) buffer.writeEnum(value.localObserverMode());
        }, buffer -> {
            UUID match = null;
            Identifier dimension = null;
            if (buffer.readBoolean()) { match = buffer.readUUID(); dimension = buffer.readIdentifier(); }
            int count = buffer.readVarInt();
            if (count < 0 || count > 4096) throw new IllegalArgumentException("Invalid presence count");
            Map<UUID, PlayerPresence> players = new HashMap<>();
            for (int i = 0; i < count; i++) players.put(buffer.readUUID(), buffer.readEnum(PlayerPresence.class));
            ObserverMode mode = buffer.readBoolean() ? buffer.readEnum(ObserverMode.class) : null;
            if (match == null && mode != null) throw new IllegalArgumentException("Observer without a match");
            return new PlayerPresenceSnapshotPayload(match, dimension, players, mode);
        });
    @Override public Type<PlayerPresenceSnapshotPayload> type() { return TYPE; }
}
