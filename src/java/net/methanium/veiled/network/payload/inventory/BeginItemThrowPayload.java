package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BeginItemThrowPayload(UUID nonce, UUID operationId, UUID matchId, long token, int selectedSlot)
        implements CustomPacketPayload {
    public static final Type<BeginItemThrowPayload> TYPE = new Type<>(Veiled.id("begin_item_throw_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BeginItemThrowPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, BeginItemThrowPayload::nonce,
        UUIDUtil.STREAM_CODEC, BeginItemThrowPayload::operationId,
        UUIDUtil.STREAM_CODEC, BeginItemThrowPayload::matchId,
        ByteBufCodecs.LONG, BeginItemThrowPayload::token,
        ByteBufCodecs.VAR_INT, BeginItemThrowPayload::selectedSlot,
        BeginItemThrowPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
