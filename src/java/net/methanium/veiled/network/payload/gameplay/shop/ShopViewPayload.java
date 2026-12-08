package net.methanium.veiled.network.payload.gameplay.shop;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ShopViewPayload(UUID matchId, UUID openRequestId, long revision, boolean available, boolean mutationsAllowed, int coins, int day,
        List<Offer> offers, List<Order> pendingOrders) implements CustomPacketPayload {
    public ShopViewPayload {
        offers = List.copyOf(offers); pendingOrders = List.copyOf(pendingOrders);
        if (!available && (coins != 0 || !offers.isEmpty() || !pendingOrders.isEmpty())) throw new IllegalArgumentException("Unavailable shop contains private data");
    }
    public ShopViewPayload(UUID matchId, UUID openRequestId, long revision, boolean available, int coins, int day,
            List<Offer> offers, List<Order> pendingOrders) {
        this(matchId, openRequestId, revision, available, available, coins, day, offers, pendingOrders);
    }
    public ShopViewPayload(UUID matchId, UUID openRequestId, long revision, int coins, int day, List<Offer> offers, List<Order> pendingOrders) {
        this(matchId, openRequestId, revision, true, coins, day, offers, pendingOrders);
    }
    public record Offer(String productId, String definitionId, ItemKind kind, int price) {}
    public record Order(UUID orderId, String productId, String definitionId, int chargedCoins, int deliveryDay,
            PublicShopOrderStatus status, boolean cancellable) {}

    public static final Type<ShopViewPayload> TYPE = new Type<>(Veiled.id("shop_view"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ShopViewPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.matchId()); buf.writeUUID(value.openRequestId()); buf.writeVarLong(value.revision());
            buf.writeBoolean(value.available()); buf.writeBoolean(value.mutationsAllowed());
            buf.writeVarInt(value.coins()); buf.writeVarInt(value.day());
            buf.writeVarInt(value.offers().size());
            value.offers().forEach(offer -> {
                buf.writeUtf(offer.productId(), 128); buf.writeUtf(offer.definitionId(), 128);
                buf.writeUtf(offer.kind().name(), 64); buf.writeVarInt(offer.price());
            });
            buf.writeVarInt(value.pendingOrders().size());
            value.pendingOrders().forEach(order -> {
                buf.writeUUID(order.orderId()); buf.writeUtf(order.productId(), 128);
                buf.writeUtf(order.definitionId(), 128); buf.writeVarInt(order.chargedCoins());
                buf.writeVarInt(order.deliveryDay()); buf.writeUtf(order.status().name(), 64);
                buf.writeBoolean(order.cancellable());
            });
        }, buf -> {
            UUID matchId = buf.readUUID(); UUID openId = buf.readUUID(); long revision = buf.readVarLong();
            boolean available = buf.readBoolean(); boolean mutationsAllowed = buf.readBoolean();
            int coins = buf.readVarInt(); int day = buf.readVarInt();
            int offerCount = boundedCount(buf.readVarInt(), 128, "offer");
            List<Offer> offers = new ArrayList<>(offerCount);
            for (int i = 0; i < offerCount; i++) offers.add(new Offer(buf.readUtf(128), buf.readUtf(128),
                ItemKind.valueOf(buf.readUtf(64)), buf.readVarInt()));
            int orderCount = boundedCount(buf.readVarInt(), 128, "order");
            List<Order> orders = new ArrayList<>(orderCount);
            for (int i = 0; i < orderCount; i++) {
                UUID id = buf.readUUID(); String productId = buf.readUtf(128); String definitionId = buf.readUtf(128);
                int charged = buf.readVarInt(); int deliveryDay = buf.readVarInt();
                PublicShopOrderStatus status;
                try { status = PublicShopOrderStatus.valueOf(buf.readUtf(64)); }
                catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Invalid shop order status", invalid); }
                orders.add(new Order(id, productId, definitionId, charged, deliveryDay, status, buf.readBoolean()));
            }
            return new ShopViewPayload(matchId, openId, revision, available, mutationsAllowed, coins, day, List.copyOf(offers), List.copyOf(orders));
        });
    private static int boundedCount(int count, int maximum, String name) {
        if (count < 0 || count > maximum) throw new IllegalArgumentException("Invalid " + name + " count");
        return count;
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
