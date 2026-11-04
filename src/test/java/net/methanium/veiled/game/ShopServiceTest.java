package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.methanium.veiled.game.economy.EconomyConfig;
import net.methanium.veiled.game.economy.IncomeService;
import net.methanium.veiled.game.economy.ShopService;
import net.methanium.veiled.game.economy.WalletService;
import net.methanium.veiled.game.economy.StockPolicy;
import net.methanium.veiled.game.item.ItemKind;
import org.junit.jupiter.api.Test;

class ShopServiceTest {
    @Test
    void earlierAcceptedOrderReservesLastStockAndReceiptsDoNotRevealIt() {
        EconomyConfig defaults = EconomyConfig.defaults();
        EconomyConfig config = new EconomyConfig(1000, defaults.minimumDailyIncome(), 1,
            defaults.maximumPendingOrders(), defaults.prices());
        WalletService wallets = new WalletService();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        wallets.initialize(alice, 1000);
        wallets.initialize(bob, 1000);
        ShopService shop = new ShopService(config, wallets, 1);

        var first = shop.placeOrder(alice, UUID.randomUUID(), ItemKind.CAMERA, 1, true);
        var second = shop.placeOrder(bob, UUID.randomUUID(), ItemKind.CAMERA, 1, true);

        assertEquals(first.deliveryDay(), second.deliveryDay());
        assertEquals(650, wallets.balance(alice));
        assertEquals(650, wallets.balance(bob));
        var settlement = shop.settleMorning(2);
        assertEquals(alice, settlement.deliveries().getFirst().buyer());
        assertEquals(bob, settlement.refunds().getFirst().buyer());
        assertEquals(1000, wallets.balance(bob));
        assertEquals(settlement, shop.settleMorning(2));
        assertEquals(1000, wallets.balance(bob));
    }

    @Test
    void retryingPurchaseDoesNotDebitAgain() {
        WalletService wallets = new WalletService();
        UUID player = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        wallets.initialize(player, 100);
        ShopService shop = new ShopService(EconomyConfig.defaults(), wallets, 1);

        var first = shop.placeOrder(player, request, ItemKind.NOTEBOOK, 1, true);
        var retry = shop.placeOrder(player, request, ItemKind.NOTEBOOK, 1, true);

        assertEquals(first, retry);
        assertEquals(75, wallets.balance(player));
        assertThrows(IllegalArgumentException.class,
            () -> shop.placeOrder(player, request, ItemKind.SEAL, 1, true));
        assertThrows(IllegalArgumentException.class,
            () -> shop.placeOrder(player, request, ItemKind.NOTEBOOK, 2, true));
        assertThrows(IllegalArgumentException.class,
            () -> shop.placeOrder(player, request, ItemKind.NOTEBOOK, 1, false));
        assertTrue(shop.pendingOrders(player).contains(first));
    }

    @Test
    void morningIncomeIsAtLeastTheConfiguredMinimumAndPaidOnce() {
        WalletService wallets = new WalletService();
        UUID player = UUID.randomUUID();
        wallets.initialize(player, 20);
        IncomeService income = new IncomeService(75,
            new GameRandom(RandomDomain.ECONOMY.seed(42)), wallets);

        int paid = income.payForDay(player, 1);
        int balanceAfterFirstPayment = wallets.balance(player);

        assertTrue(paid >= 75);
        assertEquals(0, income.payForDay(player, 1));
        assertEquals(balanceAfterFirstPayment, wallets.balance(player));
    }

    @Test
    void fiveMorningMinimumCoversCameraAndColorFilm() {
        var config = EconomyConfig.defaults();
        WalletService wallets = new WalletService();
        UUID player = UUID.randomUUID();
        wallets.initialize(player, config.startingCoins());
        IncomeService income = new IncomeService(config.minimumDailyIncome(),
            new GameRandom(RandomDomain.ECONOMY.seed(9)), wallets);

        for (int day = 1; day <= 5; day++) income.payForDay(player, day);

        assertTrue(wallets.balance(player) >= config.prices().get(ItemKind.CAMERA) + config.prices().get(ItemKind.FILM_COLOR));
    }

    @Test
    void restockHonorsPerProductMaximumAndDoesNotRescueAnEarlierOrder() {
        EconomyConfig defaults = EconomyConfig.defaults();
        var policies = new java.util.EnumMap<ItemKind, StockPolicy>(ItemKind.class);
        policies.putAll(defaults.stockPolicies());
        policies.put(ItemKind.CAMERA, new StockPolicy(1, 1, 0, 10));
        EconomyConfig config = new EconomyConfig(1000, defaults.minimumDailyIncome(), 1,
            defaults.maximumPendingOrders(), defaults.prices(), policies);
        WalletService wallets = new WalletService();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID carol = UUID.randomUUID();
        UUID dave = UUID.randomUUID();
        for (UUID player : java.util.List.of(alice, bob, carol, dave)) wallets.initialize(player, 1000);
        ShopService shop = new ShopService(config, wallets, 1, 7);

        var first = shop.placeOrder(alice, UUID.randomUUID(), ItemKind.CAMERA, 1, true);
        var second = shop.placeOrder(bob, UUID.randomUUID(), ItemKind.CAMERA, 1, true);
        var dayTwo = shop.settleMorning(2);
        assertEquals(first.orderId(), dayTwo.deliveries().getFirst().id());
        assertEquals(second.orderId(), dayTwo.refunds().getFirst().id());

        var third = shop.placeOrder(carol, UUID.randomUUID(), ItemKind.CAMERA, 2, true);
        var fourth = shop.placeOrder(dave, UUID.randomUUID(), ItemKind.CAMERA, 2, true);
        var dayThree = shop.settleMorning(3);
        assertTrue(dayThree.deliveries().stream().anyMatch(order -> order.id().equals(third.orderId())));
        assertTrue(dayThree.refunds().stream().anyMatch(order -> order.id().equals(fourth.orderId())));
    }

    @Test
    void morningFulfillmentRetryReusesCameraAndAttachmentIds() {
        EconomyConfig defaults = EconomyConfig.defaults();
        EconomyConfig config = new EconomyConfig(1000, defaults.minimumDailyIncome(), 1,
            defaults.maximumPendingOrders(), defaults.prices());
        UUID player = UUID.randomUUID();
        var systems = new net.methanium.veiled.game.item.MatchItemSystems(UUID.randomUUID(), config, 1,
            java.util.Set.of(player), 88, new GameRandom(RandomDomain.FORENSICS.seed(88)),
            new GameRandom(RandomDomain.ECONOMY.seed(88)), new MemoryPhotoRepository());
        var order = systems.shop().placeOrder(player, UUID.randomUUID(), ItemKind.CAMERA, 1, true);

        var first = systems.beginMorning(2, 20, java.util.Map.of(player, false));
        var retry = systems.beginMorning(2, 20, java.util.Map.of(player, false));
        var fulfillment = systems.fulfillment().fulfillment(order.orderId());

        assertEquals(first, retry);
        assertEquals(1, first.deliveries().size());
        assertEquals(2, fulfillment.createdItems().size());
        assertEquals(fulfillment.createdItems().getFirst(), first.deliveries().getFirst().id());
        assertEquals(new net.methanium.veiled.game.item.ItemLocation.Contained(
            fulfillment.createdItems().getFirst(), 0),
            systems.items().require(fulfillment.createdItems().getLast()).location());
    }

    @Test
    void distinctLensProductsKeepTheirDefinitionsThroughOrderAndDelivery() {
        var config = EconomyConfig.defaults();
        config = new EconomyConfig(1000, config.minimumDailyIncome(), config.initialShopStockMultiplier(),
            config.maximumPendingOrders(), config.prices(), config.stockPolicies(), config.products());
        UUID player = UUID.randomUUID();
        var systems = new net.methanium.veiled.game.item.MatchItemSystems(UUID.randomUUID(), config, 1,
            java.util.Set.of(player), 88, new GameRandom(RandomDomain.FORENSICS.seed(88)),
            new GameRandom(RandomDomain.ECONOMY.seed(88)), new MemoryPhotoRepository());
        int offerDay = 0;
        net.methanium.veiled.game.economy.ShopOffer offer = null;
        for (int day = 1; day <= 100 && offer == null; day++) {
            int requestedDay = day;
            offer = systems.shop().offers(player, day).stream()
                .filter(candidate -> candidate.kind() == ItemKind.LENS).findFirst().orElse(null);
            if (offer != null) offerDay = requestedDay;
        }
        org.junit.jupiter.api.Assertions.assertNotNull(offer);
        var order = systems.shop().placeOrder(player, UUID.randomUUID(), offer.productId(), offerDay, true);
        var settlement = systems.shop().settleMorning(offerDay + 1);
        var delivered = systems.fulfillment().prepare(settlement.deliveries().getFirst(), 20);

        assertEquals(offer.productId(), order.productId());
        assertEquals(config.products().get(offer.productId()).definitionId(), delivered.definitionId());
    }

    private static final class MemoryPhotoRepository implements net.methanium.veiled.game.photography.PhotographRepository {
        @Override public StoredPhoto persist(UUID id, byte[] submitted,
                net.methanium.veiled.game.photography.FilmState.Type type) { return new StoredPhoto("hash", submitted.length); }
        @Override public byte[] read(UUID id) { return new byte[0]; }
        @Override public void deleteAll() {}
    }
}
