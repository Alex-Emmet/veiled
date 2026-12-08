package net.methanium.veiled.network.payload.setup.snapshot;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.setup.MatchSetupViewCodec;
import net.methanium.veiled.network.view.setup.room.MatchSetupView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MatchSetupPayload(MatchSetupView view, boolean open) implements CustomPacketPayload {
    public static final Type<MatchSetupPayload> TYPE = new Type<>(Veiled.id("match_setup"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchSetupPayload> CODEC = StreamCodec.composite(
        MatchSetupViewCodec.CODEC, MatchSetupPayload::view, ByteBufCodecs.BOOL, MatchSetupPayload::open, MatchSetupPayload::new);
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
