package net.methanium.veiled.network.payload.setup.roster;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetRoleEnabledPayload(String roleId, boolean enabled) implements CustomPacketPayload {
    public static final Type<SetRoleEnabledPayload> TYPE = new Type<>(Veiled.id("set_role_enabled"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetRoleEnabledPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8, SetRoleEnabledPayload::roleId,
        ByteBufCodecs.BOOL, SetRoleEnabledPayload::enabled, SetRoleEnabledPayload::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
