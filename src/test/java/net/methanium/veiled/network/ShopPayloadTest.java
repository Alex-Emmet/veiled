package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.network.payload.gameplay.shop.PublicShopOrderStatus;
import net.methanium.veiled.network.payload.gameplay.shop.ShopAction;
import net.methanium.veiled.network.payload.gameplay.shop.ShopNotificationPayload;
import net.methanium.veiled.network.payload.gameplay.shop.ShopOrderResultPayload;
import net.methanium.veiled.network.payload.gameplay.shop.ShopResultCode;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class ShopPayloadTest {
    @Test
    void structuredShopViewPreservesDistinctProductsWithSameKind() {
        UUID match = UUID.randomUUID(); UUID orderId = UUID.randomUUID();
        var payload = new ShopViewPayload(match, UUID.randomUUID(), 12, 400, 3,
            List.of(new ShopViewPayload.Offer("telephoto", "veiled:lens_telephoto", ItemKind.LENS, 65),
                new ShopViewPayload.Offer("long", "veiled:lens_long", ItemKind.LENS, 100)),
            List.of(new ShopViewPayload.Order(orderId, "telephoto", "veiled:lens_telephoto", 65, 4,
                PublicShopOrderStatus.PENDING, true)));
        assertViewRoundTrips(payload);
    }

    @Test
    void resultPayloadKeepsActionAndNullableOrderId() {
        var payload = new ShopOrderResultPayload(UUID.randomUUID(), UUID.randomUUID(), ShopAction.CANCEL,
            ShopResultCode.ORDER_NOT_FOUND, null, 230);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            ShopOrderResultPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, ShopOrderResultPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }

    @Test
    void notificationKeepsItsCommittedOrderIdentity() {
        var payload = new ShopNotificationPayload(UUID.randomUUID(), UUID.randomUUID(), "veiled:camera", "delivered", 350);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            ShopNotificationPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, ShopNotificationPayload.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
            assertEquals("shop_notification_v2", payload.type().id().getPath());
        } finally { buffer.release(); }
    }

    @Test
    void malformedShopStatusIsRejected() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            buffer.writeUUID(UUID.randomUUID()); buffer.writeUUID(UUID.randomUUID()); buffer.writeVarLong(1);
            buffer.writeBoolean(true); buffer.writeBoolean(true);
            buffer.writeVarInt(0); buffer.writeVarInt(1); buffer.writeVarInt(0); buffer.writeVarInt(1);
            buffer.writeUUID(UUID.randomUUID()); buffer.writeUtf("camera", 128); buffer.writeUtf("veiled:camera", 128);
            buffer.writeVarInt(350); buffer.writeVarInt(2); buffer.writeUtf("UNKNOWN", 64); buffer.writeBoolean(true);
            assertThrows(IllegalArgumentException.class, () -> ShopViewPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }
    @Test void unavailableProjectionRoundTripsWithoutPrivateData() {
        var payload = new ShopViewPayload(UUID.randomUUID(), UUID.randomUUID(), 2, false, 0, 3, List.of(), List.of());
        assertViewRoundTrips(payload);
    }

    private static void assertViewRoundTrips(ShopViewPayload payload) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            ShopViewPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, ShopViewPayload.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }
}
