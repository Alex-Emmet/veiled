package net.methanium.veiled.network.payload.gameplay;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationGraphRequestPayload(UUID matchId, String hash) implements CustomPacketPayload {
    public static final Type<NavigationGraphRequestPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("navigation_graph_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationGraphRequestPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUtf(value.hash(), 64); },
        buf -> new NavigationGraphRequestPayload(buf.readUUID(), buf.readUtf(64)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
