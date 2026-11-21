package net.methanium.veiled.game.items.item;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.session.random.*;

import java.util.Set;
import java.util.UUID;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.items.document.ContractService;
import net.methanium.veiled.game.items.document.DocumentStore;
import net.methanium.veiled.game.items.document.DocumentReadService;
import net.methanium.veiled.game.items.document.MailService;
import net.methanium.veiled.game.items.document.NotebookService;
import net.methanium.veiled.game.items.document.SealService;
import net.methanium.veiled.game.items.economy.EconomyConfig;
import net.methanium.veiled.game.items.economy.IncomeService;
import net.methanium.veiled.game.items.economy.ShopService;
import net.methanium.veiled.game.items.economy.ShopFulfillmentService;
import net.methanium.veiled.game.items.economy.WalletService;
import net.methanium.veiled.game.items.photography.PhotographRepository;
import net.methanium.veiled.game.items.photography.PhotographyService;

/** Match-scoped owner of item-related services. */
public final class MatchItemSystems {
    private final ItemCustodyService custody;
    private final ItemService items;
    private final ItemDefinitionRegistry definitions;
    private final ItemApplicationService operations;
    private final WalletService wallets;
    private final ShopService shop;
    private final IncomeService income;
    private final FingerprintService fingerprints;
    private final DocumentStore documents;
    private final NotebookService notebooks;
    private final DocumentReadService documentReads;
    private final SealService seals;
    private final ContractService contracts;
    private final MailService mail;
    private final PhotographyService photography;
    private final ShopFulfillmentService fulfillment;
    private final Map<Integer, MorningItemResult> mornings = new HashMap<>();
    private final Map<Integer, Map<UUID, MatchItem>> preparedMornings = new HashMap<>();
    private boolean closing;
    private boolean closed;

    public MatchItemSystems(UUID matchId, EconomyConfig economy, int participantCount, Set<UUID> participants,
            long seed, GameRandom forensicRandom, GameRandom economyRandom, PhotographRepository photographs) {
        custody = new ItemCustodyService();
        items = new ItemService(matchId, custody);
        definitions = ItemDefinitionRegistry.standard();
        documents = new DocumentStore();
        notebooks = new NotebookService(documents, items);
        documentReads = new DocumentReadService(items, documents);
        seals = new SealService(documents, items);
        contracts = new ContractService(documents, items);
        mail = new MailService(documents, items);
        photography = new PhotographyService(matchId, items, photographs);
        fulfillment = new ShopFulfillmentService(items, documents, photography, definitions);
        fingerprints = new FingerprintService(custody, forensicRandom);
        operations = new ItemApplicationService(items, photography, seals, contracts, mail, fingerprints, notebooks);
        wallets = new WalletService();
        for (UUID playerId : participants) wallets.initialize(playerId, economy.startingCoins());
        shop = new ShopService(economy, wallets, participantCount, seed);
        income = new IncomeService(economy.income(), seed, wallets);
    }

    public ItemCustodyService custody() { return custody; }
    public ItemService items() { return items; }
    public ItemDefinitionRegistry definitions() { return definitions; }
    public ItemApplicationService operations() { return operations; }
    public WalletService wallets() { return wallets; }
    public ShopService shop() { return shop; }
    public IncomeService income() { return income; }
    public FingerprintService fingerprints() { return fingerprints; }
    public DocumentStore documents() { return documents; }
    public NotebookService notebooks() { return notebooks; }
    public DocumentReadService documentReads() { return documentReads; }
    public SealService seals() { return seals; }
    public ContractService contracts() { return contracts; }
    public MailService mail() { return mail; }
    public PhotographyService photography() { return photography; }
    public ShopFulfillmentService fulfillment() { return fulfillment; }

    public MorningItemResult beginMorning(int day, long tick, Map<UUID, Boolean> incomeBonuses) {
        if (closing) throw new IllegalStateException("Match item systems are closed");
        MorningItemResult previous = mornings.get(day);
        if (previous != null) return previous;
        ShopService.Settlement settlement = shop.settleMorning(day, income);
        Map<UUID, MatchItem> prepared = preparedMornings.computeIfAbsent(day, ignored -> new HashMap<>());
        for (var order : settlement.deliveries()) {
            MatchItem item = fulfillment.prepare(order, tick);
            shop.markPrepared(order.id());
            prepared.put(order.id(), item);
        }
        incomeBonuses.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .forEach(entry -> income.payForDay(entry.getKey(), day, entry.getValue()));
        List<MatchItem> deliveries = settlement.deliveries().stream()
            .map(order -> prepared.get(order.id())).filter(java.util.Objects::nonNull)
            .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        deliveries.addAll(mail.deliverMorning(day, tick));
        MorningItemResult result = new MorningItemResult(day, deliveries, settlement.refunds());
        mornings.put(day, result);
        return result;
    }

    public void close() {
        if (closed) return;
        closing = true;
        operations.close();
        shop.terminate();
        photography.cancelAllExposures();
        mornings.clear();
        preparedMornings.clear();
        closed = true;
    }

    public List<MatchItem> retryShopPreparation(long tick) {
        if (closing) return List.of();
        List<MatchItem> prepared = new ArrayList<>();
        for (var order : shop.awaitingPreparation()) {
            MatchItem item = fulfillment.prepare(order, tick);
            shop.markPrepared(order.id());
            prepared.add(item);
        }
        return List.copyOf(prepared);
    }

    public void onItemMaterialized(UUID itemId) {
        if (closing) return;
        UUID orderId = fulfillment.orderIdForPrimaryItem(itemId);
        fulfillment.markItemMaterialized(itemId);
        if (orderId != null) shop.markDelivered(orderId);
    }
}
