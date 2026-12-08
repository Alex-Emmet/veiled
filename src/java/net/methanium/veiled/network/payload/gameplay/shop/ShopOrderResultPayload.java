package net.methanium.veiled.network.payload.gameplay.shop;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ShopOrderResultPayload(UUID matchId, UUID requestId, ShopAction action, ShopResultCode code,
        UUID orderId, int balance) implements CustomPacketPayload {
    public static final Type<ShopOrderResultPayload> TYPE = new Type<>(Veiled.id("shop_order_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ShopOrderResultPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.matchId()); buf.writeUUID(value.requestId());
            buf.writeUtf(value.action().name(), 64); buf.writeUtf(value.code().name(), 64);
            buf.writeBoolean(value.orderId() != null); if (value.orderId() != null) buf.writeUUID(value.orderId());
            buf.writeVarInt(value.balance());
        }, buf -> {
            UUID match = buf.readUUID(); UUID request = buf.readUUID();
            ShopAction action; ShopResultCode code;
            try { action = ShopAction.valueOf(buf.readUtf(64)); code = ShopResultCode.valueOf(buf.readUtf(64)); }
            catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Invalid shop result identifier", invalid); }
            UUID order = buf.readBoolean() ? buf.readUUID() : null;
            return new ShopOrderResultPayload(match, request, action, code, order, buf.readVarInt());
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
