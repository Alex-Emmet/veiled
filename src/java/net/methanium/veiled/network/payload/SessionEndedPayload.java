package net.methanium.veiled.network.payload;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SessionEndedPayload() implements CustomPacketPayload {
    public static final Type<SessionEndedPayload> TYPE = new Type<>(Veiled.id("session_ended"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SessionEndedPayload> CODEC =
        StreamCodec.unit(new SessionEndedPayload());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
