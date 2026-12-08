package net.methanium.veiled.network.payload.setup.roster;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.setup.RosterSetupViewCodec;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RosterSetupPayload(RosterSetupView view, boolean open) implements CustomPacketPayload {
    public static final Type<RosterSetupPayload> TYPE = new Type<>(Veiled.id("roster_setup_v3"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RosterSetupPayload> CODEC =
        StreamCodec.composite(RosterSetupViewCodec.CODEC, RosterSetupPayload::view,
            net.minecraft.network.codec.ByteBufCodecs.BOOL, RosterSetupPayload::open, RosterSetupPayload::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
