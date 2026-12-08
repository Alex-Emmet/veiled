package net.methanium.veiled.network.payload.setup.room;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LobbySetupAccessPayload(boolean allowed, boolean inventoryRestricted) implements CustomPacketPayload {
    public static final Type<LobbySetupAccessPayload> TYPE = new Type<>(Veiled.id("lobby_setup_access"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LobbySetupAccessPayload> CODEC =
        StreamCodec.composite(ByteBufCodecs.BOOL, LobbySetupAccessPayload::allowed,
            ByteBufCodecs.BOOL, LobbySetupAccessPayload::inventoryRestricted, LobbySetupAccessPayload::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
