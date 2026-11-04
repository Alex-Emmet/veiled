package net.methanium.veiled.network.payload.gameplay;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.item.ItemKind;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ShopViewPayload(UUID matchId, int coins, int day, List<Offer> offers,
        List<String> pendingOrders) implements CustomPacketPayload {
    public record Offer(String productId, String definitionId, ItemKind kind, int price) {
        public Offer(ItemKind kind, int price) { this(kind.name().toLowerCase(java.util.Locale.ROOT),
            "veiled:" + kind.name().toLowerCase(java.util.Locale.ROOT), kind, price); }
    }

    public static final Type<ShopViewPayload> TYPE = new Type<>(Veiled.id("shop_view"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ShopViewPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.matchId());
            buf.writeVarInt(value.coins());
            buf.writeVarInt(value.day());
            buf.writeVarInt(value.offers().size());
            value.offers().forEach(offer -> {
                buf.writeUtf(offer.productId(), 128);
                buf.writeUtf(offer.definitionId(), 128);
                buf.writeUtf(offer.kind().name(), 64);
                buf.writeVarInt(offer.price());
            });
            buf.writeVarInt(value.pendingOrders().size());
            value.pendingOrders().forEach(order -> buf.writeUtf(order, 256));
        }, buf -> {
            UUID matchId = buf.readUUID();
            int coins = buf.readVarInt();
            int day = buf.readVarInt();
            int offerCount = buf.readVarInt();
            if (offerCount < 0 || offerCount > 128) throw new IllegalArgumentException("Invalid offer count");
            List<Offer> offers = new ArrayList<>(offerCount);
            for (int i = 0; i < offerCount; i++) offers.add(new Offer(buf.readUtf(128), buf.readUtf(128),
                ItemKind.valueOf(buf.readUtf(64)), buf.readVarInt()));
            int orderCount = buf.readVarInt();
            if (orderCount < 0 || orderCount > 128) throw new IllegalArgumentException("Invalid pending order count");
            List<String> orders = new ArrayList<>(orderCount);
            for (int i = 0; i < orderCount; i++) orders.add(buf.readUtf(256));
            return new ShopViewPayload(matchId, coins, day, List.copyOf(offers), List.copyOf(orders));
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
