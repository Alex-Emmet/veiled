package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record StartMatchPayload(long expectedSetupRevision) implements CustomPacketPayload {
    public static final Type<StartMatchPayload> TYPE = new Type<>(Veiled.id("start_match"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StartMatchPayload> CODEC = StreamCodec.of(
        (buf, payload) -> buf.writeVarLong(payload.expectedSetupRevision()), buf -> new StartMatchPayload(buf.readVarLong()));
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
