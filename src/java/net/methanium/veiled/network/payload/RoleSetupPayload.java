package net.methanium.veiled.network.payload;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.RoleSetupViewCodec;
import net.methanium.veiled.network.view.RoleSetupView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RoleSetupPayload(RoleSetupView view, boolean open) implements CustomPacketPayload {
    public static final Type<RoleSetupPayload> TYPE = new Type<>(Veiled.id("role_setup"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RoleSetupPayload> CODEC =
        StreamCodec.composite(RoleSetupViewCodec.CODEC, RoleSetupPayload::view,
            net.minecraft.network.codec.ByteBufCodecs.BOOL, RoleSetupPayload::open, RoleSetupPayload::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
