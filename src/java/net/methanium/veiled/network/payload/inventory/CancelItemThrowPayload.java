package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CancelItemThrowPayload(UUID nonce, UUID operationId, UUID matchId, long token) implements CustomPacketPayload {
    public static final Type<CancelItemThrowPayload> TYPE = new Type<>(Veiled.id("cancel_item_throw"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CancelItemThrowPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, CancelItemThrowPayload::nonce,
        UUIDUtil.STREAM_CODEC, CancelItemThrowPayload::operationId,
        UUIDUtil.STREAM_CODEC, CancelItemThrowPayload::matchId,
        ByteBufCodecs.LONG, CancelItemThrowPayload::token,
        CancelItemThrowPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
