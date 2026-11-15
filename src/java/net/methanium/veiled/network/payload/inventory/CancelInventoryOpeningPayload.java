package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CancelInventoryOpeningPayload(int containerId, UUID requestId) implements CustomPacketPayload {
    public static final Type<CancelInventoryOpeningPayload> TYPE = new Type<>(Veiled.id("cancel_inventory_opening"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CancelInventoryOpeningPayload> CODEC = StreamCodec.of(
        (buf, payload) -> { buf.writeVarInt(payload.containerId()); buf.writeUUID(payload.requestId()); },
        buf -> new CancelInventoryOpeningPayload(buf.readVarInt(), buf.readUUID()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
