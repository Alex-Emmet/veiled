package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CancelInventoryOpeningPayload(UUID nonce, UUID operationId, InventoryMenuKey menu) implements CustomPacketPayload {
    public static final Type<CancelInventoryOpeningPayload> TYPE = new Type<>(Veiled.id("cancel_inventory_opening_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CancelInventoryOpeningPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, CancelInventoryOpeningPayload::nonce,
        UUIDUtil.STREAM_CODEC, CancelInventoryOpeningPayload::operationId,
        InventoryMenuKey.STREAM_CODEC, CancelInventoryOpeningPayload::menu,
        CancelInventoryOpeningPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
