package net.methanium.veiled.network.receiver.gameplay;

import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.network.VeiledNetworking;
import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.items.economy.ShopFailureCode;
import net.methanium.veiled.game.items.economy.ShopOrder;
import net.methanium.veiled.game.items.economy.ShopPurchaseException;
import net.methanium.veiled.game.items.economy.ShopReceipt;
import net.methanium.veiled.network.payload.gameplay.shop.CancelShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.shop.PlaceShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.shop.RequestShopViewPayload;
import net.methanium.veiled.network.payload.gameplay.shop.ShopAction;
import net.methanium.veiled.network.payload.gameplay.shop.ShopOrderResultPayload;
import net.methanium.veiled.network.payload.gameplay.shop.ShopResultCode;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload;
import net.methanium.veiled.network.payload.gameplay.shop.PublicShopOrderStatus;
import net.methanium.veiled.server.ServerRuntime;

public final class ShopNetworking {
    private static final UUID NO_OPEN_REQUEST = new UUID(0, 0);
    private ShopNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(RequestShopViewPayload.TYPE, RequestShopViewPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PlaceShopOrderPayload.TYPE, PlaceShopOrderPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CancelShopOrderPayload.TYPE, CancelShopOrderPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ShopViewPayload.TYPE, ShopViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ShopOrderResultPayload.TYPE, ShopOrderResultPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.gameplay.shop.ShopNotificationPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.shop.ShopNotificationPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(RequestShopViewPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                var manager = ServerRuntime.get(context.server());
                GameSession session = manager.session();
                requireParticipant(session, payload.matchId(), player.getUUID());
                ((net.methanium.veiled.server.match.MinecraftMatchHost) session.host()).shopViews().send(session, player, payload.openRequestId());
            } catch (RuntimeException failure) { VeiledNetworking.sendFailure(player, "request_shop_view", failure); }
        });
        ServerPlayNetworking.registerGlobalReceiver(PlaceShopOrderPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                var manager = ServerRuntime.get(context.server());
                GameSession session = manager.session();
                requireParticipant(session, payload.matchId(), player.getUUID());
                requireTimedRequest(payload.requestId());
                boolean eligibleToBuy = net.methanium.veiled.server.item.physical.MatchPhysicalAccess.canShop(manager, session, player)
                    && activeShop(session);
                ShopReceipt receipt = session.playerActions().placeShopOrder(player.getUUID(), payload.requestId(), payload.productId(),
                    payload.expectedPrice(), eligibleToBuy);
                ShopResultCode outcome = switch (receipt.status()) {
                    case CANCELLED -> ShopResultCode.CANCELLED;
                    case REFUNDED -> ShopResultCode.REFUNDED;
                    default -> ShopResultCode.ACCEPTED;
                };
                sendResult(player, session, payload.requestId(), ShopAction.PURCHASE, outcome,
                    receipt.orderId());
                session.host().publishShopEvents(session);
                ((net.methanium.veiled.server.match.MinecraftMatchHost) session.host()).shopViews().send(session, player, NO_OPEN_REQUEST);
            } catch (ShopPurchaseException rejection) {
                sendRejection(player, context.server(), payload.matchId(), payload.requestId(), ShopAction.PURCHASE, rejection.code());
                refreshAfterRejection(player, context.server(), payload.matchId());
            } catch (RuntimeException failure) { VeiledNetworking.sendFailure(player, "place_shop_order", failure); }
        });
        ServerPlayNetworking.registerGlobalReceiver(CancelShopOrderPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = ServerRuntime.get(context.server()).session();
                requireParticipant(session, payload.matchId(), player.getUUID());
                requireTimedRequest(payload.requestId());
                ShopReceipt receipt = session.playerActions().cancelShopOrder(player.getUUID(), payload.orderId(), payload.requestId(),
                    net.methanium.veiled.server.item.physical.MatchPhysicalAccess.canShop(ServerRuntime.get(context.server()), session, player));
                sendResult(player, session, payload.requestId(), ShopAction.CANCEL, ShopResultCode.CANCELLED, receipt.orderId());
                session.host().publishShopEvents(session);
                ((net.methanium.veiled.server.match.MinecraftMatchHost) session.host()).shopViews().send(session, player, NO_OPEN_REQUEST);
            } catch (ShopPurchaseException rejection) {
                sendRejection(player, context.server(), payload.matchId(), payload.requestId(), ShopAction.CANCEL, rejection.code());
                refreshAfterRejection(player, context.server(), payload.matchId());
            } catch (RuntimeException failure) { VeiledNetworking.sendFailure(player, "cancel_shop_order", failure); }
        });
    }

    private static void requireTimedRequest(UUID requestId) {
        if (!net.methanium.veiled.game.items.item.transaction.ItemRequestIds.timed(requestId)) {
            throw new ShopPurchaseException(ShopFailureCode.SHOP_UNAVAILABLE);
        }
    }

    private static void requireParticipant(GameSession session, UUID matchId, UUID playerId) {
        if (session == null || !session.matchId().value().equals(matchId)) throw new IllegalStateException("Match is not active");
        session.requireParticipant(playerId);
    }
    private static boolean activeShop(GameSession session) {
        return session.phase() != MatchPhase.STARTING && session.phase() != MatchPhase.GAME_END;
    }

    public static net.methanium.veiled.server.match.ShopViewPublisher.Content project(GameSession session, UUID playerId) {
        var offers = session.shop().offers(playerId, session.round()).stream().map(offer -> {
            var product = session.shop().product(offer.productId());
            return new ShopViewPayload.Offer(offer.productId(), product.definitionId(), offer.kind(), offer.displayedPrice());
        }).toList();
        List<ShopViewPayload.Order> orders = session.shop().pendingOrders(playerId).stream().map(ShopNetworking::publicOrder).toList();
        return new net.methanium.veiled.server.match.ShopViewPublisher.Content(true, session.shop().balance(playerId), session.round(), offers, orders);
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
            ((net.methanium.veiled.server.match.MinecraftMatchHost) session.host()).shopViews().send(session, player, NO_OPEN_REQUEST);
        }
    }

}
