package net.methanium.veiled.network.payload.setup.map;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SelectMatchMapPayload(String mapId, boolean clearOverrides) implements CustomPacketPayload {
    public static final Type<SelectMatchMapPayload> TYPE = new Type<>(Veiled.id("select_match_map"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SelectMatchMapPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8, SelectMatchMapPayload::mapId, ByteBufCodecs.BOOL,
        SelectMatchMapPayload::clearOverrides, SelectMatchMapPayload::new);
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
