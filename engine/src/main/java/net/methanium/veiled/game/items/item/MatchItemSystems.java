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
    public record MorningJobKey(UUID matchId, int day, long generation) {}

    private final UUID matchId;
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
    private final Map<Integer, MorningPreparation> preparations = new HashMap<>();
    private long generation;
    private boolean closing;
    private boolean closed;

    public MatchItemSystems(UUID matchId, EconomyConfig economy, int participantCount, Set<UUID> participants,
            long seed, GameRandom forensicRandom, GameRandom economyRandom, PhotographRepository photographs) {
        this(matchId, economy, participantCount, participants, seed, forensicRandom, economyRandom, photographs, () -> {});
    }

    public MatchItemSystems(UUID matchId, EconomyConfig economy, int participantCount, Set<UUID> participants,
            long seed, GameRandom forensicRandom, GameRandom economyRandom, PhotographRepository photographs,
            Runnable requireOwnerThread) {
        this.matchId = matchId;
        custody = new ItemCustodyService();
        items = new ItemService(matchId, custody, requireOwnerThread);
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
    public boolean closing() { return closing; }
    public boolean preparingMorning() { return preparations.values().stream().anyMatch(value -> value.result == null); }

    private long allowanceTick = Long.MIN_VALUE;
    private net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget allowance;

    public void expireRequests(long wallMillis) {
        operations.expireCaptureRequests(wallMillis);
        shop.expireRequests(wallMillis);
    }

    public void settleExposures(net.methanium.veiled.game.session.state.GameSession session, long tick) {
        photography.commitStoredExposures(tick);
        photography.expireExposures(tick);
        photography.acknowledgeExposureCompletions(
            session.host().deliverExposureCompletions(session, photography.pendingExposureCompletions()));
    }

    public net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget allowanceForTick(long tick) {
        if (allowance == null || allowanceTick != tick) {
            allowanceTick = tick;
            allowance = new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(16);
        }
        return allowance;
    }

    public MorningPreparation prepareMorning(int day, long tick, Map<UUID, Boolean> incomeBonuses) {
        return prepareMorning(day, tick, () -> incomeBonuses);
    }

    public MorningPreparation prepareMorning(int day, long tick, java.util.function.Supplier<Map<UUID, Boolean>> incomeBonuses) {
        if (closing) throw new IllegalStateException("Match item systems are closed");
        return preparations.computeIfAbsent(day, ignored -> new MorningPreparation(day, tick, incomeBonuses.get()));
    }

    public final class MorningPreparation {
        private final int day;
        private final long tick;
        private final long capturedGeneration = generation;
        private final ShopService.MorningSettlement settlement;
        private final IncomeService.DayPayments payments;
        private final MailService.MorningDelivery letters;
        private final List<MatchItem> deliveries = new ArrayList<>();
        private int productIndex;
        private boolean cancelled;
        private MorningItemResult result;

        private MorningPreparation(int day, long tick, Map<UUID, Boolean> bonuses) {
            this.day = day;
            this.tick = tick;
            settlement = shop.beginSettlement(day);
            payments = income.beginDay(day, bonuses);
            letters = mail.beginMorning(day, tick);
        }

        public boolean advance(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
            if (closing || cancelled || capturedGeneration != generation) return false;
            if (result != null) return true;
            if (!settlement.advance(budget, income)) return false;
            var orders = settlement.completedValue().deliveries();
            while (productIndex < orders.size()) {
                if (!budget.trySpend()) return false;
                var order = orders.get(productIndex);
                MatchItem item = fulfillment.prepare(order, tick);
                shop.markPrepared(order.id());
                deliveries.add(item);
                productIndex++;
            }
            if (!payments.advance(budget) || !letters.advance(budget)) return false;
            deliveries.addAll(letters.completedValue());
            result = new MorningItemResult(day, deliveries, settlement.completedValue().refunds());
            return true;
        }

        public MorningJobKey key() { return new MorningJobKey(matchId, day, capturedGeneration); }

        public MorningItemResult completedValue() {
            if (result == null) throw new IllegalStateException("Morning preparation is incomplete");
            return result;
        }

        public void cancel() { cancelled = true; }
    }

    public MorningItemResult advanceMorning(int day, long tick, Map<UUID, Boolean> incomeBonuses,
            net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget allowance) {
        MorningPreparation preparation = prepareMorning(day, tick, incomeBonuses);
        return preparation.advance(allowance) ? preparation.completedValue() : null;
    }

    public MorningItemResult beginMorning(int day, long tick, Map<UUID, Boolean> incomeBonuses) {
        return advanceMorning(day, tick, incomeBonuses,
            new net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget(Long.MAX_VALUE));
    }

    public void close() {
        if (closed) return;
        closing = true;
        generation++;
        preparations.values().forEach(MorningPreparation::cancel);
        preparations.clear();
        fulfillment.clearMaterializations();
        operations.close();
        shop.terminate();
        photography.cancelAllExposures();
        closed = true;
    }

    public List<MatchItem> retryShopPreparation(long tick) {
        return retryShopPreparation(tick, allowanceForTick(tick));
    }

    public List<MatchItem> retryShopPreparation(long tick,
            net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
        if (closing || preparingMorning()) return List.of();
        List<MatchItem> prepared = new ArrayList<>();
        long sequence = -1;
        for (var order = shop.nextAwaitingPreparation(sequence); order != null && budget.trySpend();
                order = shop.nextAwaitingPreparation(sequence)) {
            MatchItem item = fulfillment.prepare(order, tick);
            shop.markPrepared(order.id());
            prepared.add(item);
            sequence = order.sequence();
        }
        return List.copyOf(prepared);
    }

    public void retainMaterialization(MatchItem item) {
        if (closing || !items.require(item.id()).equals(item))
            throw new IllegalStateException("Materialization item is no longer current");
        fulfillment.retainMaterialization(item.id());
    }

    public void onItemMaterialized(MatchItem item) {
        if (closing || !items.require(item.id()).equals(item)) return;
        onItemMaterialized(item.id());
    }

    private void onItemMaterialized(UUID itemId) {
        if (closing) return;
        UUID orderId = fulfillment.orderIdForPrimaryItem(itemId);
        fulfillment.markItemMaterialized(itemId);
        if (orderId != null) shop.markDelivered(orderId);
        fulfillment.completeMaterialization(itemId);
    }
}
