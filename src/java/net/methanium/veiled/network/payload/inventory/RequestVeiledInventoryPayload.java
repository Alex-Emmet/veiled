package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestVeiledInventoryPayload(UUID nonce, UUID matchId, UUID requestId) implements CustomPacketPayload {
    public static final Type<RequestVeiledInventoryPayload> TYPE = new Type<>(Veiled.id("request_inventory_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestVeiledInventoryPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, RequestVeiledInventoryPayload::nonce,
        UUIDUtil.STREAM_CODEC, RequestVeiledInventoryPayload::matchId,
        UUIDUtil.STREAM_CODEC, RequestVeiledInventoryPayload::requestId,
        RequestVeiledInventoryPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
