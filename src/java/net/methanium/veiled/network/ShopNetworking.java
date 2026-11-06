package net.methanium.veiled.network;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.economy.ShopFailureCode;
import net.methanium.veiled.game.economy.ShopOrder;
import net.methanium.veiled.game.economy.ShopOrderStatus;
import net.methanium.veiled.game.economy.ShopPurchaseException;
import net.methanium.veiled.game.economy.ShopReceipt;
import net.methanium.veiled.network.payload.gameplay.CancelShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.PlaceShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.RequestShopViewPayload;
import net.methanium.veiled.network.payload.gameplay.ShopAction;
import net.methanium.veiled.network.payload.gameplay.ShopOrderResultPayload;
import net.methanium.veiled.network.payload.gameplay.ShopResultCode;
import net.methanium.veiled.network.payload.gameplay.ShopViewPayload;
import net.methanium.veiled.network.payload.gameplay.PublicShopOrderStatus;
import net.methanium.veiled.server.ServerRuntime;

public final class ShopNetworking {
    private static final UUID NO_OPEN_REQUEST = new UUID(0, 0);
    private static final AtomicLong REVISIONS = new AtomicLong();
    private ShopNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(RequestShopViewPayload.TYPE, RequestShopViewPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PlaceShopOrderPayload.TYPE, PlaceShopOrderPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CancelShopOrderPayload.TYPE, CancelShopOrderPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ShopViewPayload.TYPE, ShopViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ShopOrderResultPayload.TYPE, ShopOrderResultPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.gameplay.ShopNotificationPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.ShopNotificationPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(RequestShopViewPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                var manager = ServerRuntime.get(context.server());
                GameSession session = manager.session();
                requireParticipant(session, payload.matchId(), player.getUUID());
                if (!net.methanium.veiled.server.item.MatchPhysicalAccess.canShop(manager, session, player)) {
                    throw new ShopPurchaseException(ShopFailureCode.SHOP_UNAVAILABLE);
                }
                requireActiveShop(session);
                ServerPlayNetworking.send(player, view(session, player.getUUID(), payload.openRequestId()));
            } catch (RuntimeException failure) { reportFailure(player, "request_shop_view", failure); }
        });
        ServerPlayNetworking.registerGlobalReceiver(PlaceShopOrderPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                var manager = ServerRuntime.get(context.server());
                GameSession session = manager.session();
                requireParticipant(session, payload.matchId(), player.getUUID());
                boolean eligibleToBuy = net.methanium.veiled.server.item.MatchPhysicalAccess.canShop(manager, session, player)
                    && activeShop(session);
                ShopReceipt receipt = session.shop().placeOrder(player.getUUID(), payload.requestId(), payload.productId(),
                    session.round(), eligibleToBuy, payload.expectedPrice());
                ShopResultCode outcome = switch (receipt.status()) {
                    case CANCELLED -> ShopResultCode.CANCELLED;
                    case REFUNDED -> ShopResultCode.REFUNDED;
                    default -> ShopResultCode.ACCEPTED;
                };
                sendResult(player, session, payload.requestId(), ShopAction.PURCHASE, outcome,
                    receipt.orderId());
                session.host().publishShopEvents(session);
                ServerPlayNetworking.send(player, view(session, player.getUUID(), NO_OPEN_REQUEST));
            } catch (ShopPurchaseException rejection) {
                sendRejection(player, context.server(), payload.matchId(), payload.requestId(), ShopAction.PURCHASE, rejection.code());
                refreshAfterRejection(player, context.server(), payload.matchId());
            } catch (RuntimeException failure) { reportFailure(player, "place_shop_order", failure); }
        });
        ServerPlayNetworking.registerGlobalReceiver(CancelShopOrderPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = ServerRuntime.get(context.server()).session();
                requireParticipant(session, payload.matchId(), player.getUUID());
                ShopReceipt receipt = session.shop().cancelOrder(player.getUUID(), payload.orderId());
                sendResult(player, session, payload.requestId(), ShopAction.CANCEL, ShopResultCode.CANCELLED, receipt.orderId());
                session.host().publishShopEvents(session);
                ServerPlayNetworking.send(player, view(session, player.getUUID(), NO_OPEN_REQUEST));
            } catch (ShopPurchaseException rejection) {
                sendRejection(player, context.server(), payload.matchId(), payload.requestId(), ShopAction.CANCEL, rejection.code());
                refreshAfterRejection(player, context.server(), payload.matchId());
            } catch (RuntimeException failure) { reportFailure(player, "cancel_shop_order", failure); }
        });
    }

    private static void requireParticipant(GameSession session, UUID matchId, UUID playerId) {
        if (session == null || !session.matchId().value().equals(matchId)) throw new IllegalStateException("Match is not active");
        session.requireParticipant(playerId);
    }
    private static void requireActiveShop(GameSession session) {
        if (!activeShop(session)) throw new ShopPurchaseException(ShopFailureCode.SHOP_UNAVAILABLE);
    }
    private static boolean activeShop(GameSession session) {
        return session.phase() != MatchPhase.STARTING && session.phase() != MatchPhase.GAME_END;
    }

    private static ShopViewPayload view(GameSession session, UUID playerId, UUID openRequestId) {
        var offers = session.shop().offers(playerId, session.round()).stream().map(offer -> {
            var product = session.shop().product(offer.productId());
            return new ShopViewPayload.Offer(offer.productId(), product.definitionId(), offer.kind(), offer.displayedPrice());
        }).toList();
        List<ShopViewPayload.Order> orders = session.shop().pendingOrders(playerId).stream().map(ShopNetworking::publicOrder).toList();
        return new ShopViewPayload(session.matchId().value(), openRequestId, REVISIONS.incrementAndGet(),
            session.shop().balance(playerId), session.round(), offers, orders);
    }
    private static ShopViewPayload.Order publicOrder(ShopOrder order) {
        PublicShopOrderStatus status = switch (order.status()) {
            case PENDING -> PublicShopOrderStatus.PENDING;
            case READY_FOR_FULFILLMENT, PREPARED -> PublicShopOrderStatus.PREPARING;
            case DELIVERED -> PublicShopOrderStatus.DELIVERED;
            case CANCELLED -> PublicShopOrderStatus.CANCELLED;
            case REFUNDED -> PublicShopOrderStatus.REFUNDED;
        };
        return new ShopViewPayload.Order(order.id(), order.productId(), order.definitionId(), order.price(),
            order.placedDay() + 1, status, order.cancellable());
    }
    private static void sendResult(net.minecraft.server.level.ServerPlayer player, GameSession session, UUID requestId,
            ShopAction action, ShopResultCode code, UUID orderId) {
        ServerPlayNetworking.send(player, new ShopOrderResultPayload(session.matchId().value(), requestId,
            action, code, orderId, session.shop().balance(player.getUUID())));
    }
    private static void sendRejection(net.minecraft.server.level.ServerPlayer player, net.minecraft.server.MinecraftServer server,
            UUID matchId, UUID requestId,
            ShopAction action, ShopFailureCode failure) {
        ShopResultCode code = ShopResultCode.valueOf(failure.name());
        GameSession session = ServerRuntime.get(server).session();
        int balance = session != null && session.matchId().value().equals(matchId)
            ? session.shop().balance(player.getUUID()) : 0;
        ServerPlayNetworking.send(player, new ShopOrderResultPayload(matchId, requestId, action, code, null, balance));
    }
    private static void refreshAfterRejection(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.server.MinecraftServer server, UUID matchId) {
        GameSession session = ServerRuntime.get(server).session();
        if (session != null && session.matchId().value().equals(matchId)) {
            ServerPlayNetworking.send(player, view(session, player.getUUID(), NO_OPEN_REQUEST));
        }
    }
    private static void reportFailure(net.minecraft.server.level.ServerPlayer player, String action, Throwable failure) {
        VeiledNetworking.sendFailure(player, action,
            new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.action", List.of(action)), failure);
    }
}
