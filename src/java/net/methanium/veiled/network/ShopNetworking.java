package net.methanium.veiled.network;

import java.util.List;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.economy.ShopReceipt;
import net.methanium.veiled.network.payload.gameplay.PlaceShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.RequestShopViewPayload;
import net.methanium.veiled.network.payload.gameplay.ShopOrderReceiptPayload;
import net.methanium.veiled.network.payload.gameplay.ShopViewPayload;
import net.methanium.veiled.server.ServerRuntime;

public final class ShopNetworking {
    private ShopNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(RequestShopViewPayload.TYPE, RequestShopViewPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PlaceShopOrderPayload.TYPE, PlaceShopOrderPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ShopViewPayload.TYPE, ShopViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ShopOrderReceiptPayload.TYPE, ShopOrderReceiptPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(RequestShopViewPayload.TYPE, (payload, context) -> {
            var player = context.player();
            var manager = ServerRuntime.get(context.server());
            try {
                GameSession session = manager.session();
                requireMatchParticipant(session, payload.matchId(), player.getUUID());
                requireOpen(session);
                ServerPlayNetworking.send(player, view(session, player.getUUID()));
            } catch (RuntimeException failure) {
                reportFailure(player, "request_shop_view", failure);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(PlaceShopOrderPayload.TYPE, (payload, context) -> {
            var player = context.player();
            var manager = ServerRuntime.get(context.server());
            try {
                GameSession session = manager.session();
                requireMatchParticipant(session, payload.matchId(), player.getUUID());
                requireOpen(session);
                ShopReceipt receipt = session.shop().placeOrder(player.getUUID(), payload.requestId(), payload.productId(),
                    session.round(), true);
                ServerPlayNetworking.send(player, new ShopOrderReceiptPayload(payload.requestId(), receipt.orderId(),
                    receipt.chargedCoins(), receipt.deliveryDay(), session.shop().balance(player.getUUID())));
                ServerPlayNetworking.send(player, view(session, player.getUUID()));
            } catch (RuntimeException failure) {
                reportFailure(player, "place_shop_order", failure);
            }
        });
    }

    private static void requireMatchParticipant(GameSession session, java.util.UUID matchId, java.util.UUID playerId) {
        if (session == null || !session.matchId().value().equals(matchId)) {
            throw new IllegalStateException("Match is not active");
        }
        if (!session.requireParticipant(playerId).alive()) throw new IllegalStateException("Player cannot shop");
    }

    private static void requireOpen(GameSession session) {
        if (session.phase() != MatchPhase.MORNING && session.phase() != MatchPhase.FREE_DAY) {
            throw new IllegalStateException("Shop is closed");
        }
    }

    private static ShopViewPayload view(GameSession session, java.util.UUID playerId) {
        var offers = session.shop().offers(playerId, session.round()).stream()
            .map(offer -> new ShopViewPayload.Offer(offer.productId(),
                session.shop().product(offer.productId()).definitionId(), offer.kind(),
                offer.displayedPrice())).toList();
        List<String> pending = session.shop().pendingOrders(playerId).stream()
            .map(receipt -> receipt.kind().name() + " / " + receipt.chargedCoins() + " / " + receipt.deliveryDay())
            .toList();
        return new ShopViewPayload(session.matchId().value(), session.shop().balance(playerId), session.round(), offers, pending);
    }

    private static void reportFailure(net.minecraft.server.level.ServerPlayer player, String action, Throwable failure) {
        VeiledNetworking.sendFailure(player, action,
            new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.action", List.of(action)),
            failure);
    }
}
