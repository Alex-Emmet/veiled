package net.methanium.veiled.game.items.economy;

import net.methanium.veiled.game.session.random.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.game.items.item.transaction.RequestReplayLog;

/** Server-thread-confined shop state. Stock and wallet changes are authoritative. */
public final class ShopService {
    public record Settlement(List<ShopOrder> deliveries, List<ShopOrder> refunds) {
        public Settlement { deliveries = List.copyOf(deliveries); refunds = List.copyOf(refunds); }
    }
    private sealed interface ShopRequest {
        record Purchase(String product, Integer expectedPrice) implements ShopRequest {}
        record Cancel(UUID orderId) implements ShopRequest {}
    }

    private final EconomyConfig config;
    private final WalletService wallets;
    private final ShopCatalog catalog;
    private final int participants;
    private final long matchSeed;
    private final Map<String, Integer> stock = new HashMap<>();
    private final Map<UUID, ShopOrder> ordersById = new HashMap<>();
    private final Map<UUID, List<UUID>> ordersByBuyer = new HashMap<>();
    private final RequestReplayLog<ShopRequest, UUID> requestHistory = new RequestReplayLog<>();
    private final Map<Integer, Settlement> settlements = new HashMap<>();
    private final Map<Integer, List<ShopOrder>> settlementPlans = new HashMap<>();
    private final java.util.Set<Integer> restockedDays = new java.util.HashSet<>();
    private final List<ShopOrderEvent> events = new ArrayList<>();
    private long nextSequence;
    private final Map<UUID, Long> revisions = new HashMap<>();
    public long revision(UUID buyer) { return revisions.getOrDefault(buyer, 0L); }
    private void changed(UUID buyer) { revisions.merge(buyer, 1L, Long::sum); }
    private boolean closing;
    private boolean terminated;

    public ShopService(EconomyConfig config, WalletService wallets, int participants, long matchSeed) {
        this.config = config;
        this.wallets = wallets;
        this.catalog = new ShopCatalog(matchSeed, config.products(), config.catalog());
        this.participants = Math.max(1, participants);
        this.matchSeed = matchSeed;
        config.products().values().forEach(product -> stock.put(product.id(), product.stockPolicy().initialFor(this.participants)));
    }
    public ShopService(EconomyConfig config, WalletService wallets, int participants) {
        this(config, wallets, participants, 0L);
    }

    public ShopReceipt placeOrder(UUID player, UUID requestId, String productId, int day,
            boolean shopOpen, int expectedPrice) {
        if (player == null || requestId == null) throw new IllegalArgumentException("Invalid order request");
        var key = new RequestReplayLog.Key(player, requestId);
        var command = new ShopRequest.Purchase(productId, ItemRequestIds.timed(requestId) ? expectedPrice : null);
        UUID previous = replay(key, command);
        if (previous != null) return receipt(requireOrder(previous));
        if (closing || !shopOpen) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        if (day < 0) throw new IllegalArgumentException("Invalid day");
        ShopProduct product = config.products().get(productId);
        if (product == null) throw failure(ShopFailureCode.NOT_OFFERED);
        int serverPrice = catalog.offers(player, day).stream().filter(offer -> offer.productId().equals(productId))
            .mapToInt(ShopOffer::displayedPrice).findFirst().orElseThrow(() -> failure(ShopFailureCode.NOT_OFFERED));
        if (expectedPrice != serverPrice) throw failure(ShopFailureCode.PRICE_CHANGED);
        long boughtToday = ordersByBuyer.getOrDefault(player, List.of()).stream().map(ordersById::get)
            .filter(order -> order.productId().equals(productId) && order.placedDay() == day)
            .filter(order -> order.status() != ShopOrderStatus.CANCELLED && order.status() != ShopOrderStatus.REFUNDED).count();
        if (boughtToday >= product.maxPerBuyerPerDay()) throw failure(ShopFailureCode.PURCHASE_LIMIT);
        long pending = ordersByBuyer.getOrDefault(player, List.of()).stream().map(ordersById::get)
            .filter(order -> order.status() == ShopOrderStatus.PENDING).count();
        if (pending >= config.maximumPendingOrders()) throw failure(ShopFailureCode.TOO_MANY_PENDING);
        if (!wallets.debit(player, serverPrice)) throw failure(ShopFailureCode.INSUFFICIENT_COINS);
        boolean reserved = stock.getOrDefault(productId, 0) > 0;
        if (reserved) stock.put(productId, stock.get(productId) - 1);
        ShopOrder order = new ShopOrder(UUID.randomUUID(), requestId, player, productId,
            product.definitionId(), product.kind(), serverPrice, day, nextSequence++, reserved, ShopOrderStatus.PENDING);
        storeOrder(order);
        requestHistory.remember(key, command, order.id());
        events.add(event(order));
        changed(player);
        return receipt(order);
    }

    public ShopReceipt cancelOrder(UUID buyer, UUID orderId, UUID requestId) {
        var key = new RequestReplayLog.Key(buyer, requestId);
        var command = new ShopRequest.Cancel(orderId);
        UUID previous = replay(key, command);
        if (previous != null) return receipt(requireOrder(previous));
        var result = cancelOrder(buyer, orderId);
        requestHistory.remember(key, command, orderId);
        return result;
    }

    private UUID replay(RequestReplayLog.Key key, ShopRequest command) {
        if (closing) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        return switch (requestHistory.admit(key, command)) {
            case RequestReplayLog.Admission.Fresh<UUID> fresh -> null;
            case RequestReplayLog.Admission.Replay<UUID> replay -> replay.result();
            case RequestReplayLog.Admission.Conflict<UUID> conflict -> throw failure(ShopFailureCode.CONFLICTING_REQUEST);
            case RequestReplayLog.Admission.Unavailable<UUID> unavailable -> throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        };
    }

    public ShopReceipt cancelOrder(UUID buyer, UUID orderId) {
        ShopOrder order = ordersById.get(orderId);
        if (order == null || !order.buyer().equals(buyer)) throw failure(ShopFailureCode.ORDER_NOT_FOUND);
        if (order.status() == ShopOrderStatus.CANCELLED) return receipt(order);
        if (closing) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        if (!order.cancellable()) throw failure(ShopFailureCode.TOO_LATE_TO_CANCEL);
        int restored = stock.getOrDefault(order.productId(), 0);
        if (order.stockReserved()) restored = Math.addExact(restored, 1);
        Math.addExact(wallets.balance(buyer), order.price());
        wallets.credit(buyer, order.price());
        if (order.stockReserved()) stock.put(order.productId(), restored);
        ShopOrder cancelled = order.withStatus(ShopOrderStatus.CANCELLED);
        ordersById.put(order.id(), cancelled);
        events.add(event(cancelled));
        changed(buyer);
        return receipt(cancelled);
    }

    public Settlement settleMorning(int day) {
        if (closing) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        if (day < 1) throw new IllegalArgumentException("Day must be positive");
        List<ShopOrder> plan = settlementPlans.computeIfAbsent(day, ignored -> ordersById.values().stream()
            .filter(order -> order.status() == ShopOrderStatus.PENDING)
            .filter(order -> order.placedDay() < day).sorted(Comparator.comparingLong(ShopOrder::sequence)).toList());
        validateRefundCredits(plan.stream().filter(order -> !order.stockReserved())
            .filter(order -> requireOrder(order.id()).status() == ShopOrderStatus.PENDING).toList());
        for (ShopOrder planned : plan) {
            ShopOrder order = requireOrder(planned.id());
            if (order.status() != ShopOrderStatus.PENDING) continue;
            if (order.stockReserved()) {
                ShopOrder ready = order.withStatus(ShopOrderStatus.READY_FOR_FULFILLMENT);
                ordersById.put(order.id(), ready);
                changed(order.buyer());
            } else {
                wallets.credit(order.buyer(), order.price());
                ShopOrder refunded = order.withStatus(ShopOrderStatus.REFUNDED);
                ordersById.put(order.id(), refunded);
                events.add(event(refunded));
                changed(order.buyer());
            }
        }
        if (!restockedDays.contains(day)) {
            Map<String, Integer> before = new HashMap<>(stock);
            restockForDay(day, before);
            stock.putAll(before);
            restockedDays.add(day);
        }
        List<ShopOrder> deliveries = plan.stream().map(order -> requireOrder(order.id()))
            .filter(order -> order.status() == ShopOrderStatus.READY_FOR_FULFILLMENT
                || order.status() == ShopOrderStatus.PREPARED || order.status() == ShopOrderStatus.DELIVERED).toList();
        List<ShopOrder> refunds = plan.stream().map(order -> requireOrder(order.id()))
            .filter(order -> order.status() == ShopOrderStatus.REFUNDED).toList();
        Settlement result = new Settlement(deliveries, refunds);
        settlements.put(day, result);
        return result;
    }

    public Settlement settleMorning(int day, IncomeService income) {
        Settlement result = settleMorning(day);
        result.refunds().forEach(order -> income.scheduleCompensation(order.buyer(), day + 1));
        return result;
    }

    public List<ShopOrder> awaitingPreparation() {
        return ordersById.values().stream().filter(order -> order.status() == ShopOrderStatus.READY_FOR_FULFILLMENT)
            .sorted(Comparator.comparingLong(ShopOrder::sequence)).toList();
    }

    public void markPrepared(UUID orderId) {
        if (closing) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        transition(orderId, ShopOrderStatus.READY_FOR_FULFILLMENT, ShopOrderStatus.PREPARED);
    }
    public void markDelivered(UUID orderId) {
        if (closing) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        ShopOrder order = requireOrder(orderId);
        if (order.status() == ShopOrderStatus.DELIVERED) return;
        if (order.status() != ShopOrderStatus.PREPARED) throw new IllegalStateException("Order is not prepared");
        ShopOrder delivered = order.withStatus(ShopOrderStatus.DELIVERED);
        ordersById.put(orderId, delivered);
        events.add(event(delivered));
        changed(order.buyer());
    }

    public List<ShopOrder> terminate() {
        if (terminated) return List.of();
        closing = true;
        requestHistory.close();
        List<ShopOrder> cancelled = new ArrayList<>();
        List<ShopOrder> outstanding = ordersById.values().stream().filter(value -> value.status() == ShopOrderStatus.PENDING)
            .sorted(Comparator.comparingLong(ShopOrder::sequence)).toList();
        validateRefundCredits(outstanding);
        Map<String, Integer> restoredStock = new HashMap<>(stock);
        for (ShopOrder order : outstanding) {
            if (order.stockReserved()) restoredStock.merge(order.productId(), 1, Math::addExact);
        }
        for (ShopOrder order : outstanding) {
            wallets.credit(order.buyer(), order.price());
            ShopOrder updated = order.withStatus(ShopOrderStatus.CANCELLED);
            ordersById.put(order.id(), updated);
            cancelled.add(updated);
            events.add(event(updated));
            changed(order.buyer());
        }
        stock.putAll(restoredStock);
        terminated = true;
        return List.copyOf(cancelled);
    }

    public int balance(UUID player) { return wallets.balance(player); }
    public List<ShopOrder> pendingOrders(UUID player) {
        return ordersByBuyer.getOrDefault(player, List.of()).stream().map(ordersById::get)
            .filter(order -> order.status() == ShopOrderStatus.PENDING
                || order.status() == ShopOrderStatus.READY_FOR_FULFILLMENT
                || order.status() == ShopOrderStatus.PREPARED)
            .toList();
    }
    public List<ShopOffer> offers(UUID player, int day) { return catalog.offers(player, day); }
    public ShopProduct product(String productId) {
        ShopProduct product = config.products().get(productId);
        if (product == null) throw new IllegalArgumentException("Unknown shop product");
        return product;
    }
    public ShopOrder order(UUID orderId) { return requireOrder(orderId); }
    public int availableStock(String productId) { return stock.getOrDefault(productId, 0); }
    public List<ShopOrderEvent> events() { return List.copyOf(events); }
    public void acknowledgeEvents(List<ShopOrderEvent> delivered) { events.removeAll(delivered); }

    private void restockForDay(int day, Map<String, Integer> target) {
        config.products().values().stream().sorted(Comparator.comparing(ShopProduct::id))
            .filter(product -> product.stockPolicy().shouldRestock(day)).forEach(product -> restock(product, day, target));
    }
    private void restock(ShopProduct product, int day, Map<String, Integer> target) {
        StockPolicy policy = product.stockPolicy();
        int available = target.getOrDefault(product.id(), 0);
        long reserved = ordersById.values().stream().filter(order -> order.productId().equals(product.id()))
            .filter(order -> order.status() == ShopOrderStatus.PENDING && order.stockReserved()).count();
        int capacity = Math.max(0, Math.toIntExact((long) policy.maximumStock() - available - reserved));
        long seed = RandomDomain.ECONOMY.seed(matchSeed ^ Long.rotateLeft(product.id().hashCode(), 19)
            ^ (0xD1B54A32D192ED03L * day));
        int amount = Math.toIntExact(new SplittableRandom(seed).nextLong(
            policy.minimumRestock(), (long) policy.maximumRestock() + 1));
        target.put(product.id(), Math.addExact(available, Math.min(capacity, amount)));
    }
    private void storeOrder(ShopOrder order) {
        ordersById.put(order.id(), order);
        ordersByBuyer.computeIfAbsent(order.buyer(), ignored -> new ArrayList<>()).add(order.id());
    }
    private void validateRefundCredits(List<ShopOrder> refunds) {
        Map<UUID, Integer> totals = new HashMap<>();
        for (ShopOrder order : refunds) totals.merge(order.buyer(), order.price(), Math::addExact);
        totals.forEach((buyer, amount) -> Math.addExact(wallets.balance(buyer), amount));
    }
    private void transition(UUID id, ShopOrderStatus expected, ShopOrderStatus next) {
        ShopOrder order = requireOrder(id);
        if (order.status() == next) return;
        if (order.status() != expected) throw new IllegalStateException("Invalid order transition");
        ordersById.put(id, order.withStatus(next));
        changed(order.buyer());
    }
    private ShopOrder requireOrder(UUID id) {
        ShopOrder order = ordersById.get(id);
        if (order == null) throw new IllegalArgumentException("Unknown shop order");
        return order;
    }
    private ShopReceipt receipt(ShopOrder order) {
        return new ShopReceipt(order.id(), order.productId(), order.definitionId(), order.item(), order.price(),
            order.placedDay() + 1, wallets.balance(order.buyer()), order.status());
    }
    private static ShopOrderEvent event(ShopOrder order) {
        return new ShopOrderEvent(order.buyer(), order.id(), order.definitionId(), order.status(), order.price());
    }
    private static ShopPurchaseException failure(ShopFailureCode code) { return new ShopPurchaseException(code); }
}
