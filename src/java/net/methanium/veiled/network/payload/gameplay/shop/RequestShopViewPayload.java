package net.methanium.veiled.network.payload.gameplay.shop;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestShopViewPayload(UUID matchId, UUID openRequestId) implements CustomPacketPayload {
    public static final Type<RequestShopViewPayload> TYPE = new Type<>(Veiled.id("request_shop_view"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestShopViewPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.openRequestId()); },
        buf -> new RequestShopViewPayload(buf.readUUID(), buf.readUUID()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
