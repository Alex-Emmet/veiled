package net.methanium.veiled.network.payload.gameplay.action;

import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public record GameplayRequestHeader(UUID nonce, long sequence, UUID matchId, UUID window, int round, MatchPhase phase) {
    public GameplayRequestHeader {
        if (sequence < 1 || round < 0 || ((matchId == null) != (phase == null)) || ((matchId == null) != (window == null)))
            throw new IllegalArgumentException("Invalid gameplay request context");
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, GameplayRequestHeader> CODEC = StreamCodec.of(
        (buf, header) -> {
            buf.writeUUID(header.nonce());
            buf.writeVarLong(header.sequence());
            buf.writeBoolean(header.matchId() != null);
            if (header.matchId() != null) {
                buf.writeUUID(header.matchId());
                buf.writeUUID(header.window());
                buf.writeVarInt(header.round());
                buf.writeEnum(header.phase());
            }
        }, buf -> {
            var nonce = buf.readUUID();
            long sequence = buf.readVarLong();
            return buf.readBoolean()
                ? new GameplayRequestHeader(nonce, sequence, buf.readUUID(), buf.readUUID(), buf.readVarInt(), buf.readEnum(MatchPhase.class))
                : new GameplayRequestHeader(nonce, sequence, null, null, 0, null);
        });
}
