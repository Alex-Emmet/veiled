package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record LocalLanternProxyPayload(UUID matchId, Identifier dimension, long revision, Proxy proxy)
        implements CustomPacketPayload {
    public record Proxy(UUID lanternId, BlockPos position) {}

    public static final Type<LocalLanternProxyPayload> TYPE = new Type<>(Veiled.id("local_lantern_proxy"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LocalLanternProxyPayload> CODEC = StreamCodec.of(
        (buffer, payload) -> {
            buffer.writeUUID(payload.matchId());
            buffer.writeIdentifier(payload.dimension());
            buffer.writeVarLong(payload.revision());
            buffer.writeBoolean(payload.proxy() != null);
            if (payload.proxy() != null) {
                buffer.writeUUID(payload.proxy().lanternId());
                buffer.writeBlockPos(payload.proxy().position());
            }
        }, buffer -> new LocalLanternProxyPayload(buffer.readUUID(), buffer.readIdentifier(), buffer.readVarLong(),
            buffer.readBoolean() ? new Proxy(buffer.readUUID(), buffer.readBlockPos()) : null));

    @Override public Type<LocalLanternProxyPayload> type() { return TYPE; }
}
