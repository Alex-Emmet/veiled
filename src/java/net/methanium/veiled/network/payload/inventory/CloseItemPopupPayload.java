package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CloseItemPopupPayload(int containerId, UUID popupSessionId, long generation)
        implements CustomPacketPayload {
    public static final Type<CloseItemPopupPayload> TYPE = new Type<>(Veiled.id("close_item_popup"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CloseItemPopupPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeVarInt(value.containerId());
            buf.writeUUID(value.popupSessionId());
            buf.writeVarLong(value.generation());
        },
        buf -> new CloseItemPopupPayload(buf.readVarInt(), buf.readUUID(), buf.readVarLong()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
