package net.methanium.veiled.network.payload.gameplay;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ShopNotificationPayload(UUID matchId, String definitionId, String event, int amount)
        implements CustomPacketPayload {
    public static final Type<ShopNotificationPayload> TYPE = new Type<>(Veiled.id("shop_notification"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ShopNotificationPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.matchId()); buf.writeUtf(value.definitionId(), 128);
            buf.writeUtf(value.event(), 64); buf.writeVarInt(value.amount());
        }, buf -> new ShopNotificationPayload(buf.readUUID(), buf.readUtf(128), buf.readUtf(64), buf.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
