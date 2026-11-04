package net.methanium.veiled.network.payload.match;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MatchClientLoadingPayload(UUID matchId, String dimension, int chunkX, int chunkZ, long token)
        implements CustomPacketPayload {
    public static final Type<MatchClientLoadingPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("match_client_loading"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchClientLoadingPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUtf(value.dimension(), 256);
            buf.writeInt(value.chunkX()); buf.writeInt(value.chunkZ()); buf.writeLong(value.token()); },
        buf -> new MatchClientLoadingPayload(buf.readUUID(), buf.readUtf(256), buf.readInt(), buf.readInt(), buf.readLong()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
