package net.methanium.veiled.network.payload.spatial;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LiveCartographyRequestPayload(UUID contextId, long sequence, String hash) implements CustomPacketPayload {
    public LiveCartographyRequestPayload {
        if (sequence < 0 || !hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid live document request");
    }
    public static final Type<LiveCartographyRequestPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_cartography_request_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LiveCartographyRequestPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.contextId()); buf.writeVarLong(value.sequence()); buf.writeUtf(value.hash(), 64); },
        buf -> new LiveCartographyRequestPayload(buf.readUUID(), buf.readVarLong(), buf.readUtf(64)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
