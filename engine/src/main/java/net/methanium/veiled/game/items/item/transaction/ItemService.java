package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.definitions.ItemContainerService;
import net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry;
import net.methanium.veiled.game.items.item.definitions.ItemUsageScope;
import net.methanium.veiled.game.items.item.model.ItemCreation;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.model.MatchItem;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Authoritative match item records. Mutations are confined to the match's server thread. */
public final class ItemService {
    private static final PreparedItemCompanion NO_COMPANION = new PreparedItemCompanion() {
        @Override
        public void validateCurrent() {}

        @Override
        public void applyPrepared() {}
    };

    private final UUID matchId;
    private final Runnable requireOwnerThread;
    private final Map<UUID, MatchItem> items = new HashMap<>();
    private final Map<ItemLocation, UUID> occupancy = new HashMap<>();
    private final Map<UUID, Set<UUID>> byHolder = new HashMap<>();
    private final Map<UUID, Set<UUID>> byContainer = new HashMap<>();
    private final Set<UUID> pendingDeliveries = new HashSet<>();
    private final ItemRuntimeIndexes runtimeIndexes = new ItemRuntimeIndexes();
    private final ItemCustodyService custody;
    private final ItemContainerService containers = new ItemContainerService();
    private final ItemDefinitionRegistry definitions = ItemDefinitionRegistry.standard();
    private final ItemCommitPlanner planner = new ItemCommitPlanner(this);
    private Runnable beforeDeviceCommit;
    private long itemEpoch;
    private boolean committing;
    private Throwable commitFailure;

    public ItemService(UUID matchId, ItemCustodyService custody) {
        this(matchId, custody, () -> {});
    }

    public ItemService(UUID matchId, ItemCustodyService custody, Runnable requireOwnerThread) {
        this.matchId = matchId;
        this.custody = custody;
        this.requireOwnerThread = Objects.requireNonNull(requireOwnerThread);
    }

    public MatchItem create(ItemKind kind, ItemLocation location, int remainingUses, long tick) {
        return create(UUID.randomUUID(), kind, location, remainingUses, tick);
    }

    public MatchItem create(UUID id, ItemKind kind, ItemLocation location, int remainingUses, long tick) {
        return createBatch(List.of(new ItemCreation(id, kind, location, remainingUses)), tick).getFirst();
    }

    public MatchItem create(UUID id, String definitionId, ItemLocation location, int remainingUses, long tick) {
        ItemDefinitionRegistry.ItemDefinition definition = definitions.require(definitionId);
        return createBatch(List.of(new ItemCreation(id, definition.id(), definition.kind(), location, remainingUses)), tick)
            .getFirst();
    }

    public List<MatchItem> createBatch(List<ItemCreation> creations, long tick) {
        return applyAndCreate(List.of(), creations, tick, NO_COMPANION);
    }

    public MatchItem require(UUID itemId) {
        requireUsable();
        return requireItem(itemId);
    }

    private MatchItem requireItem(UUID itemId) {
        MatchItem item = items.get(itemId);
        if (item == null) throw new IllegalArgumentException("Unknown item instance");
        return item;
    }

    public boolean controls(UUID actor, UUID itemId) {
        requireUsable();
        if (actor == null || itemId == null || !items.containsKey(itemId)) return false;
        return holderBucket(actor).contains(itemId);
    }

    public MatchItem transfer(UUID actor, UUID itemId, ItemLocation destination, long tick) {
        MatchItem item = require(itemId);
        requireActorControls(actor, item);
        return moveFromSystem(itemId, destination, tick);
    }

    public MatchItem moveFromSystem(UUID itemId, ItemLocation destination, long tick) {
        ItemTransaction transaction = beginTransaction();
        transaction.move(itemId, destination);
        commit(transaction, tick);
        return items.get(itemId);
    }

    /** Applies all changes against one projected state, so swaps never encounter transient occupancy. */
    public void apply(List<? extends ItemMutation> mutations, long tick) {
        ItemTransaction transaction = beginTransaction();
        mutations.forEach(transaction::apply);
        commit(transaction, tick);
    }

    public List<MatchItem> applyAndCreate(List<? extends ItemMutation> mutations,
            List<ItemCreation> creations, long tick) {
        return applyAndCreate(mutations, creations, tick, NO_COMPANION);
    }

    public List<MatchItem> applyAndCreate(List<? extends ItemMutation> mutations,
            List<ItemCreation> creations, long tick, PreparedItemCompanion companion) {
        ItemTransaction transaction = beginTransaction();
        mutations.forEach(transaction::apply);
        for (ItemCreation creation : creations) {
            transaction.create(new MatchItem(creation.id(), creation.definitionId(), creation.kind(), matchId,
                creation.location(), 0, initialUses(creation)));
        }
        commit(transaction, tick, companion);
        return creations.stream().map(creation -> items.get(creation.id())).toList();
    }

    // Zero film uses means a fresh roll; zero tool uses stays zero.
    private int initialUses(ItemCreation creation) {
        if (creation.remainingUses() > 0) return creation.remainingUses();
        return switch (creation.kind()) {
            case FILM_BW, FILM_COLOR -> definitions.require(creation.definitionId()).initialUses();
            default -> 0;
        };
    }

    public ItemTransaction beginTransaction() {
        requireOwnerThread.run();
        requireUsable();
        if (committing) throw new IllegalStateException("Reentrant item transaction");
        return new ItemTransaction(this, itemEpoch);
    }

    void requireEpoch(long expected) {
        requireUsable();
        if (itemEpoch != expected) throw new IllegalStateException("Item state changed during transaction");
    }

    MatchItem findAt(long expected, UUID id) {
        requireEpoch(expected);
        return items.get(id);
    }

    MatchItem requireAt(long expected, UUID id) {
        requireEpoch(expected);
        return requireItem(id);
    }

    private void requireUsable() {
        if (commitFailure != null) throw new ItemCommitFailureException(commitFailure);
    }

    public void commit(ItemTransaction transaction, long tick) {
        commit(transaction, tick, NO_COMPANION);
    }

    public void beforeDeviceCommit(Runnable invalidate) {
        requireOwnerThread.run();
        beforeDeviceCommit = Objects.requireNonNull(invalidate);
    }

    public void commit(ItemTransaction transaction, long tick, PreparedItemCompanion companion) {
        commit(transaction, tick, companion, null);
    }

    public boolean commitWorldMove(ItemMutation.Move move, long tick, PreparedItemWorldChange worldChange) {
        ItemTransaction transaction = beginTransaction();
        transaction.apply(move);
        return commit(transaction, tick, NO_COMPANION, Objects.requireNonNull(worldChange));
    }

    private boolean commit(ItemTransaction transaction, long tick, PreparedItemCompanion companion,
            PreparedItemWorldChange worldChange) {
        requireOwnerThread.run();
        requireUsable();
        if (committing) throw new IllegalStateException("Reentrant item commit");
        committing = true;
        try {
            ItemChanges changes = transaction.freezeFor(this);
            PreparedItemCommit plan = planner.prepare(changes, tick, Objects.requireNonNull(companion), matchId,
                custody, worldChange != null);
            requireEpoch(changes.baseEpoch());
            plan.companion().validateCurrent();
            requireEpoch(changes.baseEpoch());
            long nextEpoch = changes.writes().isEmpty() ? itemEpoch : Math.incrementExact(itemEpoch);

            try {
                if (beforeDeviceCommit != null && changes.writes().values().stream().anyMatch(item ->
                        audioDevice(item) || audioDevice(items.get(item.id())))) beforeDeviceCommit.run();
                if (worldChange != null && !worldChange.apply()) return false;
                runtimeIndexes.changed(items, plan.changes().writes(), tick);
                items.putAll(plan.changes().writes());
                plan.indexes().apply(occupancy, byContainer, byHolder, pendingDeliveries);
                plan.custody().apply();
                plan.companion().applyPrepared();
                itemEpoch = nextEpoch;
                return true;
            } catch (RuntimeException failure) {
                commitFailure = failure;
                throw new ItemCommitFailureException(failure);
            } catch (Error fatal) {
                commitFailure = fatal;
                throw fatal;
            }
        } finally {
            committing = false;
        }
    }

    private static boolean audioDevice(MatchItem item) {
        return item != null && switch (item.kind()) {
            case PUBLIC_BUG, PRIVATE_BUG, WAVEWATCHER, TAPE_RECORDER -> true;
            default -> false;
        };
    }

    public MatchItem changeKind(UUID actor, UUID itemId, ItemKind kind) {
        requireActorControls(actor, require(itemId));
        ItemTransaction transaction = beginTransaction();
        transaction.changeKind(itemId, kind);
        commit(transaction, 0);
        return items.get(itemId);
    }

    public MatchItem consumeUse(UUID actor, UUID itemId, int uses) {
        if (uses <= 0) throw new IllegalArgumentException("Use count must be positive");
        MatchItem item = require(itemId);
        requireActorControls(actor, item);
        if (item.remainingUses() < uses) throw new IllegalStateException("Insufficient remaining uses");

        ItemTransaction transaction = beginTransaction();
        transaction.setUses(itemId, item.remainingUses() - uses);
        commit(transaction, 0);
        return items.get(itemId);
    }

    public Map<UUID, MatchItem> snapshot() {
        return Map.copyOf(items);
    }

    public boolean contains(UUID itemId) {
        requireUsable();
        return items.containsKey(itemId);
    }

    public ItemUsageScope usageScope(UUID itemId) { return definitions.require(require(itemId).definitionId()).scope(); }

    private void requireActorControls(UUID actor, MatchItem item) {
        if (definitions.require(item.definitionId()).scope() != ItemUsageScope.MATCH_ITEM) {
            throw new IllegalArgumentException("Reference tools do not support gameplay actions");
        }
        if (!controls(actor, item.id())) throw new IllegalArgumentException("Actor does not control item");
    }

    Set<UUID> holderBucket(UUID playerId) { return byHolder.getOrDefault(playerId, Set.of()); }
    Set<UUID> containerBucket(UUID containerId) { return byContainer.getOrDefault(containerId, Set.of()); }

    public Set<UUID> itemsHeldBy(UUID playerId) {
        requireUsable();
        return Set.copyOf(holderBucket(playerId));
    }

    public Set<UUID> itemsIn(UUID containerId) {
        requireUsable();
        return Set.copyOf(containerBucket(containerId));
    }

    public UUID occupant(ItemLocation location) {
        requireUsable();
        return occupancy.get(location);
    }

    public Set<UUID> pendingDeliveries() {
        requireUsable();
        return Set.copyOf(pendingDeliveries);
    }

    public MatchItem pollDelivery(long tick) {
        requireUsable();
        var id = runtimeIndexes.pollDelivery(tick);
        return id == null ? null : requireItem(id);
    }

    public void retryDelivery(MatchItem attempted, long dueTick) {
        requireUsable();
        var current = items.get(attempted.id());
        if (current == attempted && current.location() instanceof ItemLocation.Delivery) {
            runtimeIndexes.schedule(current.id(), dueTick);
        }
    }

    public Set<UUID> groundedLanterns() {
        requireUsable();
        return runtimeIndexes.groundedLanterns();
    }

    public UUID pollDirtyHolder() {
        requireUsable();
        return runtimeIndexes.pollDirtyHolder();
    }

    public ItemContainerService containers() { return containers; }

    public void requireSlotFree(ItemLocation location) {
        requireUsable();
        if (ItemCommitPlanner.exclusive(location) && occupancy.containsKey(location)) {
            throw new IllegalStateException("Item location is occupied");
        }
    }

    void rebuildIndexes() {
        requireUsable();
        if (committing) throw new IllegalStateException("Cannot rebuild indexes during an item commit");
        Map<ItemLocation, UUID> claims = new HashMap<>();
        Map<UUID, Set<UUID>> holders = new HashMap<>();
        Map<UUID, Set<UUID>> children = new HashMap<>();
        Set<UUID> deliveries = new HashSet<>();
        var effectiveHolders = new ItemCommitPlanner.EffectiveHolders(items::get);

        for (MatchItem item : items.values()) {
            UUID id = item.id();
            ItemLocation location = item.location();
            if (!matchId.equals(item.matchId())) throw new IllegalArgumentException("Item belongs to another match");
            if (ItemCommitPlanner.exclusive(location) && claims.putIfAbsent(location, id) != null) {
                throw new IllegalStateException("Duplicate item location: " + location);
            }
            ItemCommitPlanner.validateDestination(item, items::get, containers);

            UUID holder = effectiveHolders.resolve(id);
            if (holder != null) holders.computeIfAbsent(holder, ignored -> new HashSet<>()).add(id);
            UUID parent = ItemCommitPlanner.parentOf(location);
            if (parent != null) children.computeIfAbsent(parent, ignored -> new HashSet<>()).add(id);
            if (location instanceof ItemLocation.Delivery) deliveries.add(id);
        }

        occupancy.clear();
        byHolder.clear();
        byContainer.clear();
        pendingDeliveries.clear();
        new ItemIndexDelta(Set.of(), claims, children, holders, Set.of(), deliveries)
            .apply(occupancy, byContainer, byHolder, pendingDeliveries);
        runtimeIndexes.rebuild(items);
        custody.rebuildFingerprintWeights();
    }
}
