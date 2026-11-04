package net.methanium.veiled.network.payload.setup;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestMatchSetupPayload() implements CustomPacketPayload {
    public static final Type<RequestMatchSetupPayload> TYPE = new Type<>(Veiled.id("request_match_setup"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestMatchSetupPayload> CODEC = StreamCodec.unit(new RequestMatchSetupPayload());
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
