package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ChangeItemPopupPagePayload(UUID nonce, UUID operationId, InventoryMenuKey menu, UUID popupSessionId,
        long generation, int page) implements CustomPacketPayload {
    public static final Type<ChangeItemPopupPagePayload> TYPE = new Type<>(Veiled.id("change_item_popup_page_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ChangeItemPopupPagePayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, ChangeItemPopupPagePayload::nonce,
        UUIDUtil.STREAM_CODEC, ChangeItemPopupPagePayload::operationId,
        InventoryMenuKey.STREAM_CODEC, ChangeItemPopupPagePayload::menu,
        UUIDUtil.STREAM_CODEC, ChangeItemPopupPagePayload::popupSessionId,
        ByteBufCodecs.VAR_LONG, ChangeItemPopupPagePayload::generation,
        ByteBufCodecs.VAR_INT, ChangeItemPopupPagePayload::page,
        ChangeItemPopupPagePayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
