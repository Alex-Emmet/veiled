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
    private final java.util.NavigableMap<Long, ShopOrder> pendingOrders = new java.util.TreeMap<>();
    private final java.util.NavigableMap<Long, ShopOrder> readyOrders = new java.util.TreeMap<>();
    private final Map<String, Integer> reservedStock = new HashMap<>();
    private final List<ShopProduct> settlementProducts;
    private final RequestReplayLog<ShopRequest, UUID> requestHistory = new RequestReplayLog<>();
    private final java.util.Set<UUID> settlingOrders = new java.util.HashSet<>();
    private final java.util.Deque<ShopOrderEvent> events = new java.util.ArrayDeque<>();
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
        settlementProducts = config.products().values().stream().sorted(Comparator.comparing(ShopProduct::id)).toList();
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
        if (settlingOrders.contains(orderId) || !order.cancellable())
            throw failure(ShopFailureCode.TOO_LATE_TO_CANCEL);
        int restored = stock.getOrDefault(order.productId(), 0);
        if (order.stockReserved()) restored = Math.addExact(restored, 1);
        Math.addExact(wallets.balance(buyer), order.price());
        wallets.credit(buyer, order.price());
        if (order.stockReserved()) stock.put(order.productId(), restored);
        ShopOrder cancelled = order.withStatus(ShopOrderStatus.CANCELLED);
        updateOrder(cancelled);
        events.add(event(cancelled));
        changed(buyer);
        return receipt(cancelled);
    }

    private final Map<Integer, MorningSettlement> morningWork = new HashMap<>();

    public MorningSettlement beginSettlement(int day) {
        if (closing) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        if (day < 1) throw new IllegalArgumentException("Day must be positive");
        return morningWork.computeIfAbsent(day, MorningSettlement::new);
    }

    public final class MorningSettlement {
        private final int day;
        private List<ShopOrder> plan;
        private final List<ShopOrder> deliveries = new ArrayList<>();
        private final List<ShopOrder> refunds = new ArrayList<>();
        private int orderIndex;
        private int productIndex;
        private Settlement result;

        private MorningSettlement(int day) {
            this.day = day;
            plan = pendingOrders.values().stream().filter(order -> order.placedDay() < day).toList();
            validateRefundCredits(plan.stream().filter(order -> !order.stockReserved()).toList());
            plan.forEach(order -> settlingOrders.add(order.id()));
        }

        public boolean advance(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget,
                IncomeService income) {
            if (closing) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
            while (orderIndex < plan.size()) {
                if (!budget.trySpend()) return false;
                ShopOrder order = requireOrder(plan.get(orderIndex).id());
                if (order.status() == ShopOrderStatus.PENDING) {
                    if (order.stockReserved()) {
                        order = order.withStatus(ShopOrderStatus.READY_FOR_FULFILLMENT);
                    } else {
                        wallets.credit(order.buyer(), order.price());
                        order = order.withStatus(ShopOrderStatus.REFUNDED);
                        events.add(event(order));
                    }
                    updateOrder(order);
                    changed(order.buyer());
                }
                if (order.status() == ShopOrderStatus.REFUNDED) {
                    if (income != null) income.scheduleCompensation(order.buyer(), day + 1);
                    refunds.add(order);
                } else if (order.status() == ShopOrderStatus.READY_FOR_FULFILLMENT
                        || order.status() == ShopOrderStatus.PREPARED || order.status() == ShopOrderStatus.DELIVERED) {
                    deliveries.add(order);
                }
                orderIndex++;
            }
            while (productIndex < settlementProducts.size()) {
                if (!budget.trySpend()) return false;
                ShopProduct product = settlementProducts.get(productIndex);
                if (product.stockPolicy().shouldRestock(day)) restock(product, day);
                productIndex++;
            }
            if (result == null) {
                result = new Settlement(deliveries, refunds);
                plan = List.of();
                deliveries.clear();
                refunds.clear();
            }
            return true;
        }

        public Settlement completedValue() {
            if (result == null) throw new IllegalStateException("Settlement is incomplete");
            return result;
        }
    }

    public Settlement settleMorning(int day) { return settleMorning(day, null); }

    public Settlement settleMorning(int day, IncomeService income) {
        var work = beginSettlement(day);
        work.advance(new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(Long.MAX_VALUE), income);
        var result = work.completedValue();
        if (income != null) result.refunds().forEach(order -> income.scheduleCompensation(order.buyer(), day + 1));
        return result;
    }

    public List<ShopOrder> awaitingPreparation() {
        return List.copyOf(readyOrders.values());
    }

    public ShopOrder nextAwaitingPreparation(long afterSequence) {
        var next = readyOrders.higherEntry(afterSequence);
        return next == null ? null : next.getValue();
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
        updateOrder(delivered);
        events.add(event(delivered));
        changed(order.buyer());
    }

    public List<ShopOrder> terminate() {
        if (terminated) return List.of();
        closing = true;
        requestHistory.close();
        List<ShopOrder> cancelled = new ArrayList<>();
        List<ShopOrder> outstanding = List.copyOf(pendingOrders.values());
        validateRefundCredits(outstanding);
        Map<String, Integer> restoredStock = new HashMap<>(stock);
        for (ShopOrder order : outstanding) {
            if (order.stockReserved()) restoredStock.merge(order.productId(), 1, Math::addExact);
        }
        for (ShopOrder order : outstanding) {
            wallets.credit(order.buyer(), order.price());
            ShopOrder updated = order.withStatus(ShopOrderStatus.CANCELLED);
            updateOrder(updated);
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

    public void publishEvents(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget,
            java.util.function.Predicate<ShopOrderEvent> publish) {
        int remaining = events.size();
        while (remaining-- > 0 && budget.trySpend()) {
            ShopOrderEvent event = events.getFirst();
            boolean delivered = publish.test(event);
            events.removeFirst();
            if (!delivered) events.addLast(event);
        }
    }

    private void restock(ShopProduct product, int day) {
        StockPolicy policy = product.stockPolicy();
        int available = stock.getOrDefault(product.id(), 0);
        int reserved = reservedStock.getOrDefault(product.id(), 0);
        int capacity = Math.max(0, Math.toIntExact((long) policy.maximumStock() - available - reserved));
        long seed = RandomDomain.ECONOMY.seed(matchSeed ^ Long.rotateLeft(product.id().hashCode(), 19)
            ^ (0xD1B54A32D192ED03L * day));
        int amount = Math.toIntExact(new SplittableRandom(seed).nextLong(
            policy.minimumRestock(), (long) policy.maximumRestock() + 1));
        stock.put(product.id(), Math.addExact(available, Math.min(capacity, amount)));
    }
    private void storeOrder(ShopOrder order) {
        ordersById.put(order.id(), order);
        pendingOrders.put(order.sequence(), order);
        if (order.stockReserved()) reservedStock.merge(order.productId(), 1, Integer::sum);
        ordersByBuyer.computeIfAbsent(order.buyer(), ignored -> new ArrayList<>()).add(order.id());
    }

    private void updateOrder(ShopOrder order) {
        var previous = ordersById.put(order.id(), order);
        if (previous.status() == ShopOrderStatus.PENDING) {
            pendingOrders.remove(order.sequence());
            settlingOrders.remove(order.id());
            if (order.stockReserved()) reservedStock.compute(order.productId(), (id, count) -> count == 1 ? null : count - 1);
        }
        if (order.status() == ShopOrderStatus.READY_FOR_FULFILLMENT) readyOrders.put(order.sequence(), order);
        else readyOrders.remove(order.sequence());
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
        updateOrder(order.withStatus(next));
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
