package net.methanium.veiled.network.payload.setup.snapshot;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestMatchSetupPayload(java.util.UUID requestId) implements CustomPacketPayload {
    public static final Type<RequestMatchSetupPayload> TYPE = new Type<>(Veiled.id("request_match_setup"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestMatchSetupPayload> CODEC = StreamCodec.of(
        (buf, payload) -> buf.writeUUID(payload.requestId()), buf -> new RequestMatchSetupPayload(buf.readUUID()));
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
