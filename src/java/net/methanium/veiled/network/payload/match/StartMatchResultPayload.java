package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record StartMatchResultPayload(SetupApplyResultPayload result) implements CustomPacketPayload {
    public static final Type<StartMatchResultPayload> TYPE = new Type<>(Veiled.id("start_match_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StartMatchResultPayload> CODEC = StreamCodec.of(
        (b, p) -> SetupApplyResultPayload.CODEC.encode(b, p.result()), b -> new StartMatchResultPayload(SetupApplyResultPayload.CODEC.decode(b)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
