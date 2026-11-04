package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetActiveItemPopupPayload(int containerId, UUID itemId, int sourceMenuSlot)
        implements CustomPacketPayload {
    public static final Type<SetActiveItemPopupPayload> TYPE = new Type<>(Veiled.id("set_active_item_popup"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetActiveItemPopupPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeVarInt(value.containerId()); buf.writeUUID(value.itemId()); buf.writeVarInt(value.sourceMenuSlot()); },
        buf -> new SetActiveItemPopupPayload(buf.readVarInt(), buf.readUUID(), buf.readVarInt()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
