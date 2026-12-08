package net.methanium.veiled.game.items.economy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.UUID;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.game.items.item.transaction.ReplayRetention;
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
    private record BuyerProductDay(UUID buyer, String product, int placedDay) {}

    private final EconomyConfig config;
    private final WalletService wallets;
    private final ShopCatalog catalog;
    private final int participants;
    private final long matchSeed;
    private final Map<String, Integer> stock = new HashMap<>();
    private final Map<UUID, ShopOrder> ordersById = new HashMap<>();
    private final Map<BuyerProductDay, Integer> dailyCounts = new HashMap<>();
    private final Map<UUID, Integer> pendingCounts = new HashMap<>();
    private final Map<UUID, NavigableMap<Long, ShopOrder>> visibleOrders = new HashMap<>();
    private final NavigableMap<Long, ShopOrder> pendingOrders = new TreeMap<>();
    private final NavigableMap<Long, ShopOrder> readyOrders = new TreeMap<>();
    private final Map<String, Integer> reservedStock = new HashMap<>();
    private final List<ShopProduct> settlementProducts;
    private final Map<UUID, Integer> replayPins = new HashMap<>();
    private final Map<UUID, Integer> commandPins = new HashMap<>();
    private final Map<UUID, Integer> settlementPins = new HashMap<>();
    private final RequestReplayLog<ShopRequest, UUID> requestHistory = new RequestReplayLog<>(new ReplayRetention<>() {
        @Override public void retained(RequestReplayLog.Key key, UUID orderId) {
            adjustCount(replayPins, orderId, 1);
        }

        @Override public void retired(RequestReplayLog.Key key, UUID orderId) {
            releasePin(replayPins, orderId);
        }
    });
    private final java.util.Deque<ShopOrderEvent> events = new java.util.ArrayDeque<>();
    private int purchaseDay = -1;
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

    /** Enables day-scoped admission. Standalone callers can keep historical limits by leaving it disabled. */
    public void advancePurchaseDay(int day) {
        if (day < 0 || day < purchaseDay) throw new IllegalArgumentException("Invalid purchase day");
        if (day == purchaseDay) return;
        purchaseDay = day;
        dailyCounts.keySet().removeIf(key -> key.placedDay() < day);
    }

    public void expireRequests(long wallMillis) { requestHistory.expire(wallMillis); }

    public ShopReceipt placeOrder(UUID player, UUID requestId, String productId, int day,
            boolean shopOpen, int expectedPrice) {
        if (player == null || requestId == null) throw new IllegalArgumentException("Invalid order request");
        var key = new RequestReplayLog.Key(player, requestId);
        var command = new ShopRequest.Purchase(productId, ItemRequestIds.timed(requestId) ? expectedPrice : null);
        UUID previous = replay(key, command);
        if (previous != null) return receipt(requireOrder(previous));
        if (closing || !shopOpen) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        if (day < 0) throw new IllegalArgumentException("Invalid day");
        if (purchaseDay >= 0 && day != purchaseDay) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        ShopProduct product = config.products().get(productId);
        if (product == null) throw failure(ShopFailureCode.NOT_OFFERED);
        int serverPrice = catalog.offers(player, day).stream().filter(offer -> offer.productId().equals(productId))
            .mapToInt(ShopOffer::displayedPrice).findFirst().orElseThrow(() -> failure(ShopFailureCode.NOT_OFFERED));
        if (expectedPrice != serverPrice) throw failure(ShopFailureCode.PRICE_CHANGED);
        int boughtToday = dailyCounts.getOrDefault(new BuyerProductDay(player, productId, day), 0);
        if (boughtToday >= product.maxPerBuyerPerDay()) throw failure(ShopFailureCode.PURCHASE_LIMIT);
        int pending = pendingCounts.getOrDefault(player, 0);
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
        ShopOrder order = ownedOrder(buyer, orderId);
        adjustCount(commandPins, orderId, 1);
        try {
            var result = cancelOrder(order);
            requestHistory.remember(key, command, orderId);
            return result;
        } finally {
            releasePin(commandPins, orderId);
        }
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

    private ShopOrder ownedOrder(UUID buyer, UUID orderId) {
        ShopOrder order = ordersById.get(orderId);
        if (order == null || !order.buyer().equals(buyer)) throw failure(ShopFailureCode.ORDER_NOT_FOUND);
        return order;
    }

    /** Cancels an order still active or retained for recovery. */
    public ShopReceipt cancelOrder(UUID buyer, UUID orderId) {
        return cancelOrder(ownedOrder(buyer, orderId));
    }

    private ShopReceipt cancelOrder(ShopOrder order) {
        if (order.status() == ShopOrderStatus.CANCELLED) return receipt(order);
        if (closing) throw failure(ShopFailureCode.SHOP_UNAVAILABLE);
        if (settlementPins.containsKey(order.id()) || !order.cancellable())
            throw failure(ShopFailureCode.TOO_LATE_TO_CANCEL);
        UUID buyer = order.buyer();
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
            plan.forEach(order -> adjustCount(settlementPins, order.id(), 1));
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
                releasePin(settlementPins, order.id());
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
        var abandoned = List.copyOf(settlementPins.keySet());
        settlementPins.clear();
        abandoned.forEach(this::pruneTerminalOrder);
        terminated = true;
        return List.copyOf(cancelled);
    }

    public int balance(UUID player) { return wallets.balance(player); }
    public List<ShopOrder> pendingOrders(UUID player) {
        var orders = visibleOrders.get(player);
        return orders == null ? List.of() : List.copyOf(orders.values());
    }
    public List<ShopOffer> offers(UUID player, int day) { return catalog.offers(player, day); }
    public ShopProduct product(String productId) {
        ShopProduct product = config.products().get(productId);
        if (product == null) throw new IllegalArgumentException("Unknown shop product");
        return product;
    }
    /** Looks up an active order or an order still retained for recovery. */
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
        projectOrder(null, order);
    }

    private void updateOrder(ShopOrder order) {
        var previous = ordersById.put(order.id(), order);
        if (previous.status() == ShopOrderStatus.PENDING) {
            pendingOrders.remove(order.sequence());
            if (order.stockReserved()) reservedStock.compute(order.productId(), (id, count) -> count == 1 ? null : count - 1);
        }
        if (order.status() == ShopOrderStatus.READY_FOR_FULFILLMENT) readyOrders.put(order.sequence(), order);
        else readyOrders.remove(order.sequence());
        projectOrder(previous, order);
        pruneTerminalOrder(order.id());
    }

    private void projectOrder(ShopOrder previous, ShopOrder order) {
        if (order.placedDay() >= purchaseDay) {
            var key = new BuyerProductDay(order.buyer(), order.productId(), order.placedDay());
            adjustCount(dailyCounts, key, dailyContribution(order) - dailyContribution(previous));
        }
        adjustCount(pendingCounts, order.buyer(), pendingContribution(order) - pendingContribution(previous));

        if (visibleAsPending(order)) {
            visibleOrders.computeIfAbsent(order.buyer(), ignored -> new TreeMap<>()).put(order.sequence(), order);
        } else if (visibleAsPending(previous)) {
            var visible = visibleOrders.get(order.buyer());
            visible.remove(order.sequence());
            if (visible.isEmpty()) visibleOrders.remove(order.buyer());
        }
    }

    private static int dailyContribution(ShopOrder order) {
        return order != null && order.status() != ShopOrderStatus.CANCELLED && order.status() != ShopOrderStatus.REFUNDED ? 1 : 0;
    }

    private static int pendingContribution(ShopOrder order) {
        return order != null && order.status() == ShopOrderStatus.PENDING ? 1 : 0;
    }

    private static boolean visibleAsPending(ShopOrder order) {
        return order != null && switch (order.status()) {
            case PENDING, READY_FOR_FULFILLMENT, PREPARED -> true;
            case DELIVERED, CANCELLED, REFUNDED -> false;
        };
    }

    private static <K> void adjustCount(Map<K, Integer> counts, K key, int delta) {
        if (delta == 0) return;
        int next = counts.getOrDefault(key, 0) + delta;
        if (next == 0) counts.remove(key);
        else counts.put(key, next);
    }

    private void releasePin(Map<UUID, Integer> pins, UUID orderId) {
        adjustCount(pins, orderId, -1);
        pruneTerminalOrder(orderId);
    }

    private void pruneTerminalOrder(UUID orderId) {
        var order = ordersById.get(orderId);
        if (order == null || visibleAsPending(order) || replayPins.containsKey(orderId)
                || commandPins.containsKey(orderId) || settlementPins.containsKey(orderId)) return;
        ordersById.remove(orderId);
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
