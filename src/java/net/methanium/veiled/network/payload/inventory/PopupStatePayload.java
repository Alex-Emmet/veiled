package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PopupStatePayload(int containerId, boolean open, UUID popupSessionId, UUID sourceItemId,
        int sourceMenuSlot, int page, long generation) implements CustomPacketPayload {
    public static final Type<PopupStatePayload> TYPE = new Type<>(Veiled.id("popup_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PopupStatePayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeVarInt(value.containerId());
            buf.writeBoolean(value.open());
            if (value.open()) {
                buf.writeUUID(value.popupSessionId());
                buf.writeUUID(value.sourceItemId());
                buf.writeVarInt(value.sourceMenuSlot());
                buf.writeVarInt(value.page());
            }
            buf.writeVarLong(value.generation());
        },
        buf -> {
            int containerId = buf.readVarInt();
            boolean open = buf.readBoolean();
            UUID popupId = null;
            UUID sourceId = null;
            int sourceSlot = -1;
            int page = 0;
            if (open) {
                popupId = buf.readUUID();
                sourceId = buf.readUUID();
                sourceSlot = buf.readVarInt();
                page = buf.readVarInt();
            }
            return new PopupStatePayload(containerId, open, popupId, sourceId, sourceSlot, page, buf.readVarLong());
        });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
