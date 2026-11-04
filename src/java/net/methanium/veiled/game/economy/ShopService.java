package net.methanium.veiled.game.economy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.GameRandom;
import net.methanium.veiled.game.RandomDomain;

/** Server-thread-confined shop state. Stock is reserved when the order is accepted. */
public final class ShopService {
    public record Settlement(List<ShopOrder> deliveries, List<ShopOrder> refunds) {
        public Settlement { deliveries = List.copyOf(deliveries); refunds = List.copyOf(refunds); }
    }

    private final EconomyConfig config;
    private final WalletService wallets;
    private final ShopCatalog catalog;
    private final int participants;
    private final GameRandom restockRandom;
    private final Map<String, Integer> stock = new HashMap<>();
    private final Map<UUID, List<ShopOrder>> orders = new HashMap<>();
    private final Map<RequestKey, ShopOrder> requestHistory = new HashMap<>();
    private final Map<Integer, Settlement> settlements = new HashMap<>();
    private long nextSequence;

    public ShopService(EconomyConfig config, WalletService wallets, int participants) {
        this(config, wallets, participants, 0L);
    }

    public ShopService(EconomyConfig config, WalletService wallets, int participants, long matchSeed) {
        this.config = config;
        this.wallets = wallets;
        this.catalog = new ShopCatalog(matchSeed, config.products(), true);
        this.participants = Math.max(1, participants);
        this.restockRandom = new GameRandom(RandomDomain.ECONOMY.seed(matchSeed ^ 0x5A17C0DEL));
        config.products().values().forEach(product -> stock.put(product.id(),
            Math.multiplyExact(product.stockPolicy().initialStock(), this.participants)));
    }

    public ShopReceipt placeOrder(UUID player, UUID requestId, ItemKind kind, int day, boolean shopOpen) {
        ShopOffer offer = catalog.offers(player, day).stream().filter(candidate -> candidate.kind() == kind)
            .findFirst().orElseThrow(() -> new IllegalArgumentException("Item is not offered"));
        return placeOrder(player, requestId, offer.productId(), day, shopOpen);
    }

    public ShopReceipt placeOrder(UUID player, UUID requestId, String productId, int day, boolean shopOpen) {
        if (player == null || requestId == null || day < 1) throw new IllegalArgumentException("Invalid order request");
        ShopProduct product = config.products().get(productId);
        if (product == null) throw new IllegalArgumentException("Unknown shop product");
        RequestKey key = new RequestKey(player, requestId);
        ShopOrder previous = requestHistory.get(key);
        if (previous != null) {
            if (!previous.productId().equals(productId) || previous.placedDay() != day || !shopOpen) {
                throw new IllegalArgumentException("Conflicting request ID");
            }
            return receipt(previous);
        }
        if (!shopOpen) throw new IllegalStateException("Shop is closed");
        int pending = orders.getOrDefault(player, List.of()).stream().filter(order -> !order.settled()).toList().size();
        if (pending >= config.maximumPendingOrders()) throw new IllegalStateException("Too many pending orders");
        Integer price = catalog.offers(player, day).stream().filter(offer -> offer.productId().equals(productId))
            .map(ShopOffer::displayedPrice).findFirst().orElse(null);
        if (price == null) throw new IllegalArgumentException("Product is not offered");
        if (!wallets.debit(player, price)) throw new IllegalStateException("Insufficient coins");

        boolean reserved = stock.getOrDefault(productId, 0) > 0;
        if (reserved) stock.put(productId, stock.get(productId) - 1);
        ShopOrder order = new ShopOrder(UUID.randomUUID(), player, productId, product.definitionId(), product.kind(), price, day,
            nextSequence++, reserved, false);
        orders.computeIfAbsent(player, ignored -> new ArrayList<>()).add(order);
        requestHistory.put(key, order);
        return receipt(order);
    }

    public Settlement settleMorning(int day) {
        if (day < 1) throw new IllegalArgumentException("Day must be positive");
        Settlement previous = settlements.get(day);
        if (previous != null) return previous;
        List<ShopOrder> due = orders.values().stream().flatMap(List::stream)
            .filter(order -> !order.settled() && order.placedDay() < day)
            .sorted(Comparator.comparingLong(ShopOrder::sequence)).toList();
        List<ShopOrder> deliveries = new ArrayList<>();
        List<ShopOrder> refunds = new ArrayList<>();
        for (ShopOrder order : due) {
            ShopOrder settled = order.markSettled();
            List<ShopOrder> playerOrders = orders.get(order.buyer());
            playerOrders.set(playerOrders.indexOf(order), settled);
            if (order.stockReserved()) deliveries.add(settled);
            else {
                wallets.credit(order.buyer(), order.price());
                refunds.add(settled);
            }
        }
        config.products().values().forEach(this::restock);
        Settlement result = new Settlement(deliveries, refunds);
        settlements.put(day, result);
        return result;
    }

    public Settlement settleMorning(int day, IncomeService income) {
        Settlement settlement = settleMorning(day);
        for (ShopOrder refund : settlement.refunds()) {
            income.scheduleCompensation(refund.buyer(), day + 1);
        }
        return settlement;
    }

    public int balance(UUID player) { return wallets.balance(player); }

    public List<ShopReceipt> pendingOrders(UUID player) {
        return orders.getOrDefault(player, List.of()).stream().filter(order -> !order.settled())
            .map(ShopService::receipt).toList();
    }

    public List<ShopOffer> offers(UUID player, int day) { return catalog.offers(player, day); }
    public ShopProduct product(String productId) {
        ShopProduct product = config.products().get(productId);
        if (product == null) throw new IllegalArgumentException("Unknown shop product");
        return product;
    }

    private void restock(ShopProduct product) {
        StockPolicy policy = product.stockPolicy();
        int current = stock.getOrDefault(product.id(), 0);
        int amount = restockRandom.betweenInclusive(Math.multiplyExact(policy.minimumRestock(), participants),
            Math.multiplyExact(policy.maximumRestock(), participants));
        stock.put(product.id(), Math.min(Math.multiplyExact(policy.maximumStock(), participants),
            Math.addExact(current, amount)));
    }

    private static ShopReceipt receipt(ShopOrder order) {
        return new ShopReceipt(order.id(), order.productId(), order.item(), order.price(), order.placedDay() + 1);
    }

    private record RequestKey(UUID player, UUID requestId) {}
}
