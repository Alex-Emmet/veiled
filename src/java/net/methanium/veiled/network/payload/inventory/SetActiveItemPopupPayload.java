package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

// Explicitly opens a popup; closing the current popup uses CloseItemPopupPayload.
public record SetActiveItemPopupPayload(UUID nonce, UUID operationId, InventoryMenuKey menu, long expectedGeneration,
        UUID itemId, int sourceMenuSlot) implements CustomPacketPayload {
    public static final Type<SetActiveItemPopupPayload> TYPE = new Type<>(Veiled.id("set_active_item_popup_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetActiveItemPopupPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, SetActiveItemPopupPayload::nonce,
        UUIDUtil.STREAM_CODEC, SetActiveItemPopupPayload::operationId,
        InventoryMenuKey.STREAM_CODEC, SetActiveItemPopupPayload::menu,
        ByteBufCodecs.VAR_LONG, SetActiveItemPopupPayload::expectedGeneration,
        UUIDUtil.STREAM_CODEC, SetActiveItemPopupPayload::itemId,
        ByteBufCodecs.VAR_INT, SetActiveItemPopupPayload::sourceMenuSlot,
        SetActiveItemPopupPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
