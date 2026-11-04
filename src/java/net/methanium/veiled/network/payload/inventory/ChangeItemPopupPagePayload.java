package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ChangeItemPopupPagePayload(int containerId, UUID popupSessionId, long generation, int page)
        implements CustomPacketPayload {
    public static final Type<ChangeItemPopupPagePayload> TYPE = new Type<>(Veiled.id("change_item_popup_page"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ChangeItemPopupPagePayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeVarInt(value.containerId());
            buf.writeUUID(value.popupSessionId());
            buf.writeVarLong(value.generation());
            buf.writeVarInt(value.page());
        },
        buf -> new ChangeItemPopupPagePayload(buf.readVarInt(), buf.readUUID(), buf.readVarLong(), buf.readVarInt()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
