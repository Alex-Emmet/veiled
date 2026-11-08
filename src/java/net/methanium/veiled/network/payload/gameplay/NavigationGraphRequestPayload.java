package net.methanium.veiled.network.payload.gameplay;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationGraphRequestPayload(UUID matchId, long contextSequence, String hash) implements CustomPacketPayload {
    public NavigationGraphRequestPayload(UUID id, String hash) { this(id, 0, hash); }
    public NavigationGraphRequestPayload {
        if (contextSequence < 0 || !hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid spatial graph request");
    }
    public static final Type<NavigationGraphRequestPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_navigation_request_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationGraphRequestPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeVarLong(value.contextSequence()); buf.writeUtf(value.hash(), 64); },
        buf -> new NavigationGraphRequestPayload(buf.readUUID(), buf.readVarLong(), buf.readUtf(64)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
