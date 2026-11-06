package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record FinishItemThrowPayload(UUID matchId, long token, boolean commit, boolean entireStack)
        implements CustomPacketPayload {
    public static final Type<FinishItemThrowPayload> TYPE = new Type<>(Veiled.id("finish_item_throw"));
    public static final StreamCodec<RegistryFriendlyByteBuf, FinishItemThrowPayload> CODEC = StreamCodec.of(
        (buf, payload) -> { buf.writeUUID(payload.matchId()); buf.writeLong(payload.token()); buf.writeBoolean(payload.commit()); buf.writeBoolean(payload.entireStack()); },
        buf -> new FinishItemThrowPayload(buf.readUUID(), buf.readLong(), buf.readBoolean(), buf.readBoolean()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
