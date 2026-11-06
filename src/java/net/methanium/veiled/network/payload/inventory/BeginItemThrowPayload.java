package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BeginItemThrowPayload(UUID matchId, long token, int selectedSlot) implements CustomPacketPayload {
    public static final Type<BeginItemThrowPayload> TYPE = new Type<>(Veiled.id("begin_item_throw"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BeginItemThrowPayload> CODEC = StreamCodec.of(
        (buf, payload) -> { buf.writeUUID(payload.matchId()); buf.writeLong(payload.token()); buf.writeVarInt(payload.selectedSlot()); },
        buf -> new BeginItemThrowPayload(buf.readUUID(), buf.readLong(), buf.readVarInt()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
