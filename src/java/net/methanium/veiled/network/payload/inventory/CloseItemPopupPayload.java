package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CloseItemPopupPayload(UUID nonce, UUID operationId, InventoryMenuKey menu, UUID popupSessionId, long generation)
        implements CustomPacketPayload {
    public static final Type<CloseItemPopupPayload> TYPE = new Type<>(Veiled.id("close_item_popup_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CloseItemPopupPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, CloseItemPopupPayload::nonce,
        UUIDUtil.STREAM_CODEC, CloseItemPopupPayload::operationId,
        InventoryMenuKey.STREAM_CODEC, CloseItemPopupPayload::menu,
        UUIDUtil.STREAM_CODEC, CloseItemPopupPayload::popupSessionId,
        ByteBufCodecs.VAR_LONG, CloseItemPopupPayload::generation,
        CloseItemPopupPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
