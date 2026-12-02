package net.methanium.veiled.network.payload.match;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MatchClientReadyPayload(UUID matchId, long token) implements CustomPacketPayload {
    public static final Type<MatchClientReadyPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("match_client_ready"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchClientReadyPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeLong(value.token()); },
        buf -> new MatchClientReadyPayload(buf.readUUID(), buf.readLong()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
