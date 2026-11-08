package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ItemPopupFeedbackPayload(int containerId, UUID popupSessionId, long generation,
        String translationKey) implements CustomPacketPayload {
    public static final Type<ItemPopupFeedbackPayload> TYPE = new Type<>(Veiled.id("item_popup_feedback"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ItemPopupFeedbackPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeVarInt(value.containerId());
            buf.writeUUID(value.popupSessionId());
            buf.writeVarLong(value.generation());
            buf.writeUtf(value.translationKey(), 128);
        },
        buf -> new ItemPopupFeedbackPayload(buf.readVarInt(), buf.readUUID(), buf.readVarLong(), buf.readUtf(128)));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
