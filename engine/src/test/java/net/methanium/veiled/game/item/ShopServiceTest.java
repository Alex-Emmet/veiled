package net.methanium.veiled.game.item;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.session.random.*;

import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.random.RandomDomain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.items.economy.EconomyConfig;
import net.methanium.veiled.game.items.economy.IncomePolicy;
import net.methanium.veiled.game.items.economy.IncomeService;
import net.methanium.veiled.game.items.economy.ShopFailureCode;
import net.methanium.veiled.game.items.economy.ShopOrder;
import net.methanium.veiled.game.items.economy.ShopOrderStatus;
import net.methanium.veiled.game.items.economy.ShopPricePolicy;
import net.methanium.veiled.game.items.economy.ShopPurchaseException;
import net.methanium.veiled.game.items.economy.ShopService;
import net.methanium.veiled.game.items.economy.StockPolicy;
import net.methanium.veiled.game.items.economy.WalletService;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

class ShopServiceTest {
    @Test
    void oldDefaultCatalogueGetsDevicesWithoutChangingCustomCatalogues() {
        var defaults = EconomyConfig.defaults();
        var products = new HashMap<>(defaults.products());
        List.of("door_wedge", "public_bug", "private_bug", "wavewatcher", "tape_recorder").forEach(products::remove);
        var old = new EconomyConfig(defaults.startingCoins(), defaults.income(), defaults.catalog(), 3, products);

        var upgraded = old.withDefaultDevices();
        assertEquals(defaults.products(), upgraded.products());
        assertEquals(3, upgraded.maximumPendingOrders());

        products.remove("lantern");
        var custom = new EconomyConfig(defaults.startingCoins(), defaults.income(), defaults.catalog(), 3, products);
        assertEquals(custom, custom.withDefaultDevices());
    }

    @Test
    void purchaseAndCancellationRefundExactlyOnceAndReleaseReservedStock() {
        var product = configured("camera", new StockPolicy(1, 0, 1, 1, 0, 0, 3));
        var config = config(product);
        UUID alice = UUID.randomUUID(); UUID bob = UUID.randomUUID();
        WalletService wallets = wallets(1000, alice, bob);
        var shop = new ShopService(config, wallets, 1, 4);
        int price = price(shop, alice, "camera", 1);
        int before = shop.balance(alice);
        var purchase = shop.placeOrder(alice, UUID.randomUUID(), "camera", 1, true, price);
        assertEquals(0, shop.availableStock("camera"));
        var cancelled = shop.cancelOrder(alice, purchase.orderId());
        assertEquals(ShopOrderStatus.CANCELLED, cancelled.status());
        shop.cancelOrder(alice, purchase.orderId());
        assertEquals(before, shop.balance(alice));
        assertEquals(1, shop.availableStock("camera"));
        var replacement = shop.placeOrder(alice, UUID.randomUUID(), "camera", 1, true, price);
        shop.cancelOrder(alice, replacement.orderId());
        var second = shop.placeOrder(bob, UUID.randomUUID(), "camera", 1, true, price(shop, bob, "camera", 1));
        var settlement = shop.settleMorning(2);
        assertEquals(second.orderId(), settlement.deliveries().getFirst().id());
        assertTrue(shop.pendingOrders(alice).isEmpty());
    }

    @Test
    void acceptedRequestReplaysAcrossDayAndAfterCancellation() {
        UUID player = UUID.randomUUID(); UUID request = UUID.randomUUID();
        var wallets = wallets(1000, player);
        var shop = new ShopService(EconomyConfig.defaults(), wallets, 1, 9);
        var first = shop.placeOrder(player, request, "notebook", 1, true, 25);
        shop.cancelOrder(player, first.orderId());
        wallets.credit(player, 10);
        var replay = shop.placeOrder(player, request, "notebook", 2, false, -1);
        assertEquals(first.orderId(), replay.orderId());
        assertEquals(ShopOrderStatus.CANCELLED, replay.status());
        assertEquals(1010, replay.balance());
        var conflict = assertThrows(ShopPurchaseException.class,
            () -> shop.placeOrder(player, request, "seal", 2, true, 10));
        assertEquals(ShopFailureCode.CONFLICTING_REQUEST, conflict.code());
    }

    @Test
    void indexedLimitsAndVisibleOrderSequenceFollowStatusTransitions() {
        UUID buyer = UUID.randomUUID();
        var defaults = EconomyConfig.defaults();
        var config = new EconomyConfig(defaults.startingCoins(), defaults.income(), defaults.catalog(), 1, defaults.products());
        var shop = new ShopService(config, wallets(1000, buyer), 1, 9);
        var history = new java.util.LinkedHashMap<UUID, ShopOrder>();
        int cameraPrice = price(shop, buyer, "camera", 1);
        long issuedAt = ItemRequestIds.nowMillis();
        var camera = shop.placeOrder(buyer, ItemRequestIds.createAt(issuedAt), "camera", 1, true, cameraPrice).orderId();
        history.put(camera, shop.order(camera));
        int notebookPrice = price(shop, buyer, "notebook", 1);
        assertEquals(ShopFailureCode.TOO_MANY_PENDING, assertThrows(ShopPurchaseException.class,
            () -> shop.placeOrder(buyer, UUID.randomUUID(), "notebook", 1, true, notebookPrice)).code());

        shop.settleMorning(2);
        history.put(camera, shop.order(camera));
        var notebook = shop.placeOrder(buyer, UUID.randomUUID(), "notebook", 1, true, notebookPrice).orderId();
        history.put(notebook, shop.order(notebook));
        assertVisibleOrders(shop, buyer, history);
        shop.markPrepared(camera);
        shop.markPrepared(camera);
        history.put(camera, shop.order(camera));
        assertVisibleOrders(shop, buyer, history);
        shop.markDelivered(camera);
        shop.markDelivered(camera);
        history.put(camera, shop.order(camera));
        assertVisibleOrders(shop, buyer, history);
        shop.expireRequests(issuedAt + 120_000);
        assertThrows(IllegalArgumentException.class, () -> shop.order(camera));

        assertEquals(ShopFailureCode.PURCHASE_LIMIT, assertThrows(ShopPurchaseException.class,
            () -> shop.placeOrder(buyer, UUID.randomUUID(), "camera", 1, true, cameraPrice)).code());
        shop.cancelOrder(buyer, notebook);
        history.put(notebook, shop.order(notebook));
        assertVisibleOrders(shop, buyer, history);
    }

    @Test
    void expiredPurchasesRemainCancellableAndOnlyRetainedReceiptsKeepTerminalOrders() {
        UUID buyer = UUID.randomUUID();
        var shop = new ShopService(EconomyConfig.defaults(), wallets(1000, buyer), 1, 9);
        long now = ItemRequestIds.nowMillis();
        int price = price(shop, buyer, "notebook", 1);
        var completed = new java.util.ArrayList<UUID>();
        for (int cycle = 0; cycle < 4; cycle++) {
            shop.expireRequests(now);
            var purchase = ItemRequestIds.createAt(now);
            var order = shop.placeOrder(buyer, purchase, "notebook", 1, true, price).orderId();
            now += 120_000;
            shop.expireRequests(now);
            assertEquals(ShopOrderStatus.PENDING, shop.order(order).status());
            var cancel = ItemRequestIds.createAt(now);
            var receipt = shop.cancelOrder(buyer, order, cancel);
            assertEquals(ShopOrderStatus.CANCELLED, receipt.status());
            assertEquals(receipt, shop.cancelOrder(buyer, order, cancel));
            assertEquals(1000, shop.balance(buyer));
            assertTrue(shop.pendingOrders(buyer).isEmpty());
            completed.forEach(id -> assertThrows(IllegalArgumentException.class, () -> shop.order(id)));
            completed.add(order);
        }
        shop.expireRequests(now + 120_000);
        completed.forEach(id -> assertThrows(IllegalArgumentException.class, () -> shop.order(id)));
    }

    @Test
    void earlierRefundKeepsCurrentDayLimitAndSchedulesOneFollowingDayBonus() {
        UUID buyer = UUID.randomUUID();
        var config = config(configured("camera", new StockPolicy(0, 0, 1, 1, 0, 0, 1)));
        var wallets = wallets(1000, buyer);
        var income = new IncomeService(config.income(), 9, wallets);
        var control = new IncomeService(config.income(), 9, wallets(1000, buyer));
        var shop = new ShopService(config, wallets, 1, 9);
        shop.advancePurchaseDay(1);
        var firstRequest = UUID.randomUUID();
        var first = shop.placeOrder(buyer, firstRequest, "camera", 1, true, price(shop, buyer, "camera", 1));
        shop.advancePurchaseDay(2);
        int todayPrice = price(shop, buyer, "camera", 2);
        var second = shop.placeOrder(buyer, UUID.randomUUID(), "camera", 2, true, todayPrice);

        var settlement = shop.settleMorning(2, income);
        assertEquals(List.of(first.orderId()), settlement.refunds().stream().map(ShopOrder::id).toList());
        assertEquals(settlement, shop.settleMorning(2, income));
        assertEquals(List.of(second.orderId()), shop.pendingOrders(buyer).stream().map(ShopOrder::id).toList());
        assertEquals(ShopFailureCode.PURCHASE_LIMIT, assertThrows(ShopPurchaseException.class,
            () -> shop.placeOrder(buyer, UUID.randomUUID(), "camera", 2, true, todayPrice)).code());
        assertEquals(ShopFailureCode.SHOP_UNAVAILABLE, assertThrows(ShopPurchaseException.class,
            () -> shop.placeOrder(buyer, UUID.randomUUID(), "camera", 1, true, first.chargedCoins())).code());
        var replay = shop.placeOrder(buyer, firstRequest, "camera", 1, false, first.chargedCoins());
        assertEquals(first.orderId(), replay.orderId());
        assertEquals(ShopOrderStatus.REFUNDED, replay.status());
        assertEquals(1000 - todayPrice, replay.balance());
        assertEquals(control.payForDay(buyer, 2), income.payForDay(buyer, 2));
        assertEquals(control.payForDay(buyer, 3, true), income.payForDay(buyer, 3));
        assertEquals(0, income.payForDay(buyer, 3));
        assertEquals(control.payForDay(buyer, 4), income.payForDay(buyer, 4));
    }

    private static void assertVisibleOrders(ShopService shop, UUID buyer, Map<UUID, ShopOrder> history) {
        var expected = history.values().stream().filter(order -> switch (order.status()) {
            case PENDING, READY_FOR_FULFILLMENT, PREPARED -> true;
            case DELIVERED, CANCELLED, REFUNDED -> false;
        }).toList();
        assertEquals(expected, shop.pendingOrders(buyer));
    }

    @Test
    void morningPreparationOpensTheNextPurchaseDayForMatchActions() {
        var session = TestSessionFactory.createConfiguredRoles("chef", "monk", "imp");
        SessionTestAccess.beginFreeDay(session, 0);
        var buyer = session.playersBySeat().getFirst().id();
        var actions = session.playerActions();
        assertEquals(1, actions.placeShopOrder(buyer, UUID.randomUUID(), "notebook", 25, true).deliveryDay());

        SessionTestAccess.advanceRound(session);
        var premature = assertThrows(ShopPurchaseException.class,
            () -> actions.placeShopOrder(buyer, UUID.randomUUID(), "notebook", 25, true));
        assertEquals(ShopFailureCode.SHOP_UNAVAILABLE, premature.code());
        for (int attempts = 0; session.beginMorningItems(session.round()) == null; attempts++) {
            assertTrue(attempts < 32, "Morning item preparation did not finish");
            session.tick(session.sampledServerTick() + 1);
        }

        SessionTestAccess.beginFreeDay(session, session.sampledServerTick());
        var next = actions.placeShopOrder(buyer, UUID.randomUUID(), "notebook", 25, true);
        assertEquals(2, next.deliveryDay());
    }

    @Test
    void originalPurchaseReplayReturnsItsReceiptWithoutChargingAgain() {
        UUID player = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        var shop = new ShopService(EconomyConfig.defaults(), wallets(1000, player), 1, 9);
        int expectedPrice = price(shop, player, "notebook", 1);

        var first = shop.placeOrder(player, request, "notebook", 1, true, expectedPrice);
        var replay = shop.placeOrder(player, request, "notebook", 1, true, expectedPrice);
        assertEquals(first, replay);
        assertEquals(1000 - expectedPrice, shop.balance(player));
        assertEquals(1, shop.pendingOrders(player).size());
    }

    @Test
    void refundOverflowLeavesShopClosedToAdmissionButShutdownCanRetry() {
        UUID player = UUID.randomUUID();
        var wallets = wallets(Integer.MAX_VALUE, player);
        var shop = new ShopService(EconomyConfig.defaults(), wallets, 1, 9);
        int price = price(shop, player, "notebook", 1);
        var order = shop.placeOrder(player, UUID.randomUUID(), "notebook", 1, true, price);
        wallets.credit(player, price);
        assertThrows(ArithmeticException.class, shop::terminate);
        assertEquals(ShopOrderStatus.PENDING, shop.order(order.orderId()).status());
        assertEquals(ShopFailureCode.SHOP_UNAVAILABLE, assertThrows(ShopPurchaseException.class,
            () -> shop.placeOrder(player, UUID.randomUUID(), "notebook", 1, true, price)).code());
        assertTrue(wallets.debit(player, price));
        assertEquals(List.of(order.orderId()), shop.terminate().stream().map(orderResult -> orderResult.id()).toList());
        assertEquals(Integer.MAX_VALUE, wallets.balance(player));
        assertTrue(shop.terminate().isEmpty());
    }

    @Test
    void cancellationAfterSettlementIsRejected() {
        UUID player = UUID.randomUUID();
        var wallets = wallets(1000, player);
        var shop = new ShopService(EconomyConfig.defaults(), wallets, 1, 3);
        int price = price(shop, player, "camera", 1);
        var order = shop.placeOrder(player, UUID.randomUUID(), "camera", 1, true, price);
        shop.settleMorning(2);
        int balance = shop.balance(player);
        var failure = assertThrows(ShopPurchaseException.class, () -> shop.cancelOrder(player, order.orderId()));
        assertEquals(ShopFailureCode.TOO_LATE_TO_CANCEL, failure.code());
        assertEquals(balance, shop.balance(player));
        assertEquals(1, shop.awaitingPreparation().size());
    }

    @Test
    void unreservedOrderIsRefundedAtMorningAndDoesNotGetRescuedByRestock() {
        var stock = new StockPolicy(1, 0, 1, 1, 1, 1, 1);
        var config = config(configured("camera", stock));
        UUID alice = UUID.randomUUID(); UUID bob = UUID.randomUUID();
        var shop = new ShopService(config, wallets(1000, alice, bob), 1, 7);
        var first = shop.placeOrder(alice, UUID.randomUUID(), "camera", 1, true, price(shop, alice, "camera", 1));
        var second = shop.placeOrder(bob, UUID.randomUUID(), "camera", 1, true, price(shop, bob, "camera", 1));
        var settlement = shop.settleMorning(2);
        assertEquals(first.orderId(), settlement.deliveries().getFirst().id());
        assertEquals(second.orderId(), settlement.refunds().getFirst().id());
        assertEquals(ShopOrderStatus.REFUNDED, shop.order(second.orderId()).status());
        assertEquals(1, shop.availableStock("camera"));
        var reordered = shop.placeOrder(bob, UUID.randomUUID(), "camera", 1, true, price(shop, bob, "camera", 1));
        assertEquals(ShopOrderStatus.PENDING, reordered.status());
    }

    @Test
    void productLimitResetsOnTheNextDay() {
        UUID player = UUID.randomUUID();
        var shop = new ShopService(EconomyConfig.defaults(), wallets(1000, player), 1, 15);
        var first = shop.placeOrder(player, UUID.randomUUID(), "camera", 1, true, price(shop, player, "camera", 1));
        var failure = assertThrows(ShopPurchaseException.class, () -> shop.placeOrder(player, UUID.randomUUID(),
            "camera", 1, true, price(shop, player, "camera", 1)));
        assertEquals(ShopFailureCode.PURCHASE_LIMIT, failure.code());
        shop.settleMorning(2);
        assertTrue(shop.placeOrder(player, UUID.randomUUID(), "camera", 2, true,
            price(shop, player, "camera", 2)).orderId() != null);
        assertEquals(ShopOrderStatus.READY_FOR_FULFILLMENT, shop.order(first.orderId()).status());
    }

    @Test
    void dailyPricesAreStableAndSameForAllPlayers() {
        var config = EconomyConfig.defaults();
        UUID alice = UUID.randomUUID(); UUID bob = UUID.randomUUID();
        var wallets = wallets(1000, alice, bob);
        var shop = new ShopService(config, wallets, 2, 42);
        int alicePrice = price(shop, alice, "camera", 3);
        assertEquals(alicePrice, price(shop, bob, "camera", 3));
        assertTrue(alicePrice >= 310 && alicePrice <= 390 && (alicePrice - 310) % 10 == 0);
        assertEquals(alicePrice, new ShopPricePolicy.DailyRange(350, -40, 40, 10).price(42, "camera", 3));
        assertNotEquals(0, price(shop, alice, "camera", 4));
    }

    @Test
    void stalePriceIsRejectedAndDoesNotDebit() {
        UUID player = UUID.randomUUID();
        var wallets = wallets(1000, player);
        var shop = new ShopService(EconomyConfig.defaults(), wallets, 1, 11);
        int balance = shop.balance(player);
        var failure = assertThrows(ShopPurchaseException.class,
            () -> shop.placeOrder(player, UUID.randomUUID(), "camera", 1, true, 1));
        assertEquals(ShopFailureCode.PRICE_CHANGED, failure.code());
        assertEquals(balance, shop.balance(player));
    }

    @Test
    void incomeIsDeterministicAndPaidOncePerDay() {
        UUID player = UUID.randomUUID();
        var wallets = wallets(20, player);
        var income = new IncomeService(IncomePolicy.standard(10), 12, wallets);
        int payment = income.payForDay(player, 1);
        int balance = wallets.balance(player);
        assertTrue(payment >= 10);
        assertEquals(0, income.payForDay(player, 1));
        assertEquals(balance, wallets.balance(player));
    }

    @Test
    void configuredStartingBalanceProvidesFrontLoadedPurchasingPower() {
        assertEquals(500, EconomyConfig.defaults().startingCoins());
        assertEquals(10, EconomyConfig.defaults().income().minimumDailyIncome());
    }

    @Test
    void settlementDoesNotRestockOnDayOneAndRestocksOnlyOnSchedule() {
        var product = configured("camera", new StockPolicy(1, 0, 1, 2, 1, 1, 3));
        UUID player = UUID.randomUUID();
        var shop = new ShopService(config(product), wallets(1000, player), 1, 5);
        shop.settleMorning(1);
        assertEquals(1, shop.availableStock("camera"));
        shop.settleMorning(2);
        assertEquals(1, shop.availableStock("camera"));
        shop.settleMorning(4);
        assertEquals(2, shop.availableStock("camera"));
    }

    @Test
    void cameraFulfillmentKeepsPrimaryAndAttachmentIdsOnRetry() {
        UUID player = UUID.randomUUID();
        var systems = new net.methanium.veiled.game.items.item.MatchItemSystems(UUID.randomUUID(), EconomyConfig.defaults(), 1,
            Set.of(player), 88, new GameRandom(RandomDomain.FORENSICS.seed(88)),
            new GameRandom(RandomDomain.ECONOMY.seed(88)), new MemoryPhotoRepository());
        int price = price(systems.shop(), player, "camera", 1);
        var order = systems.shop().placeOrder(player, UUID.randomUUID(), "camera", 1, true, price);
        var first = systems.beginMorning(2, 20, Map.of(player, false));
        var retry = systems.beginMorning(2, 20, Map.of(player, false));
        var fulfillment = systems.fulfillment().fulfillment(order.orderId());
        assertEquals(first, retry);
        assertEquals(1, first.deliveries().size());
        assertEquals(2, fulfillment.createdItems().size());
        assertEquals(ShopOrderStatus.PREPARED, systems.shop().order(order.orderId()).status());
        assertEquals(fulfillment.createdItems().getFirst(), first.deliveries().getFirst().id());
        assertEquals(new net.methanium.veiled.game.items.item.model.ItemLocation.Contained(fulfillment.createdItems().getFirst(), 0),
            systems.items().require(fulfillment.createdItems().getLast()).location());
    }

    @Test
    void morningPreparationRetainsInputsAcrossSingleOperationSlices() {
        UUID player = UUID.randomUUID();
        var systems = new net.methanium.veiled.game.items.item.MatchItemSystems(UUID.randomUUID(), EconomyConfig.defaults(), 1,
            Set.of(player), 88, new GameRandom(RandomDomain.FORENSICS.seed(88)),
            new GameRandom(RandomDomain.ECONOMY.seed(88)), new MemoryPhotoRepository());
        int price = price(systems.shop(), player, "camera", 1);
        var order = systems.shop().placeOrder(player, UUID.randomUUID(), "camera", 1, true, price);
        var preparation = systems.prepareMorning(2, 20, Map.of(player, false));
        assertFalse(preparation.advance(new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(0)));
        assertThrows(ShopPurchaseException.class, () -> systems.shop().cancelOrder(player, order.orderId()));
        assertEquals(preparation, systems.prepareMorning(2, 99, Map.of(player, true)));
        int slices = 0;
        while (!preparation.advance(new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(1))) {
            assertTrue(++slices < 100);
        }
        var result = preparation.completedValue();
        int balance = systems.wallets().balance(player);
        assertEquals(1, result.deliveries().size());
        assertEquals(ShopOrderStatus.PREPARED, systems.shop().order(order.orderId()).status());
        assertTrue(preparation.advance(new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(0)));
        assertEquals(balance, systems.wallets().balance(player));
        assertEquals(result, preparation.completedValue());
        systems.close();
        assertFalse(preparation.advance(new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(1)));
    }

    @Test
    void materializationObligationSurvivesCustodyChangesAndRejectsStaleAcknowledgement() {
        UUID player = UUID.randomUUID();
        var systems = new net.methanium.veiled.game.items.item.MatchItemSystems(UUID.randomUUID(), EconomyConfig.defaults(), 1,
            Set.of(player), 88, new GameRandom(88), new GameRandom(89), new MemoryPhotoRepository());
        long issuedAt = ItemRequestIds.nowMillis();
        var receipt = systems.shop().placeOrder(player, ItemRequestIds.createAt(issuedAt), "notebook", 1, true,
            price(systems.shop(), player, "notebook", 1));
        var delivery = systems.beginMorning(2, 20, Map.of(player, false)).deliveries().getFirst();
        systems.retainMaterialization(delivery);
        var held = systems.items().moveFromSystem(delivery.id(), new ItemLocation.Held(player, 0), 21);
        assertEquals(delivery.id(), systems.fulfillment().pollMaterialization());
        systems.onItemMaterialized(delivery);
        assertEquals(ShopOrderStatus.PREPARED, systems.shop().order(receipt.orderId()).status());
        assertEquals(delivery.id(), systems.fulfillment().pollMaterialization());
        var moved = systems.items().moveFromSystem(held.id(), new ItemLocation.Held(player, 1), 22);
        systems.onItemMaterialized(held);
        assertEquals(ShopOrderStatus.PREPARED, systems.shop().order(receipt.orderId()).status());
        systems.onItemMaterialized(moved);
        systems.onItemMaterialized(moved);
        assertEquals(ShopOrderStatus.DELIVERED, systems.shop().order(receipt.orderId()).status());
        assertEquals(null, systems.fulfillment().pollMaterialization());
        systems.shop().expireRequests(issuedAt + 120_000);
        assertThrows(IllegalArgumentException.class, () -> systems.shop().order(receipt.orderId()));
        systems.onItemMaterialized(moved);
        assertEquals(null, systems.fulfillment().pollMaterialization());
    }

    @Test
    void morningAndMaterializationShareOneAllowancePerLogicalTick() {
        UUID player = UUID.randomUUID();
        var systems = new net.methanium.veiled.game.items.item.MatchItemSystems(UUID.randomUUID(), EconomyConfig.defaults(), 1,
            Set.of(player), 88, new GameRandom(88), new GameRandom(89), new MemoryPhotoRepository());
        var allowance = systems.allowanceForTick(20);
        int spent = 0;
        while (allowance.trySpend()) spent++;
        assertEquals(16, spent);
        assertFalse(systems.allowanceForTick(20).trySpend());
        assertTrue(systems.allowanceForTick(21).trySpend());
    }

    @Test
    void distinctLensDefinitionsSurviveCatalogAndFulfillment() {
        var config = EconomyConfig.defaults();
        UUID player = UUID.randomUUID();
        var systems = new net.methanium.veiled.game.items.item.MatchItemSystems(UUID.randomUUID(), config, 1,
            Set.of(player), 88, new GameRandom(RandomDomain.FORENSICS.seed(88)),
            new GameRandom(RandomDomain.ECONOMY.seed(88)), new MemoryPhotoRepository());
        int offerDay = 0;
        net.methanium.veiled.game.items.economy.ShopOffer selected = null;
        for (int day = 1; day <= 100 && selected == null; day++) {
            int requestedDay = day;
            selected = systems.shop().offers(player, day).stream().filter(offer -> offer.kind() == ItemKind.LENS)
                .findFirst().orElse(null);
            if (selected != null) offerDay = requestedDay;
        }
        org.junit.jupiter.api.Assertions.assertNotNull(selected);
        var order = systems.shop().placeOrder(player, UUID.randomUUID(), selected.productId(), offerDay, true, selected.displayedPrice());
        var settlement = systems.shop().settleMorning(offerDay + 1);
        var item = systems.fulfillment().prepare(settlement.deliveries().getFirst(), 20);
        var retried = systems.fulfillment().prepare(settlement.deliveries().getFirst(), 21);
        assertEquals(selected.productId(), order.productId());
        assertEquals(config.products().get(selected.productId()).definitionId(), item.definitionId());
        assertEquals(item.id(), retried.id());
        assertEquals(1, systems.items().snapshot().size());
    }

    private static WalletService wallets(int balance, UUID... players) {
        var wallets = new WalletService();
        for (UUID player : players) wallets.initialize(player, balance);
        return wallets;
    }
    private static ShopProductFixture configured(String id, StockPolicy policy) {
        var defaults = EconomyConfig.defaults();
        return new ShopProductFixture(defaults.products().get(id), policy);
    }
    private static EconomyConfig config(ShopProductFixture fixture) {
        var products = new java.util.LinkedHashMap<>(EconomyConfig.defaults().products());
        var old = fixture.product();
        products.put(old.id(), new net.methanium.veiled.game.items.economy.ShopProduct(old.id(), old.definitionId(), old.kind(),
            old.pricePolicy(), fixture.stock(), old.offerGroup(), old.alwaysOffered(), old.variantWeight(), old.maxPerBuyerPerDay()));
        return new EconomyConfig(1000, EconomyConfig.defaults().income(), EconomyConfig.defaults().catalog(), 8, products);
    }
    private static int price(ShopService shop, UUID player, String id, int day) {
        return shop.offers(player, day).stream().filter(offer -> offer.productId().equals(id))
            .findFirst().orElseThrow().displayedPrice();
    }
    private record ShopProductFixture(net.methanium.veiled.game.items.economy.ShopProduct product, StockPolicy stock) {}
    private static final class MemoryPhotoRepository implements net.methanium.veiled.game.items.photography.PhotographRepository {
        @Override public StoredPhoto persist(UUID id, byte[] submitted, net.methanium.veiled.game.items.photography.FilmState.Type type) {
            return new StoredPhoto("hash", submitted.length);
        }
        @Override public byte[] read(UUID id) { return new byte[0]; }
        @Override public void deleteAll() {}
    }
}
