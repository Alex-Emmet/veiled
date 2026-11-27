package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.document.DocumentStore;
import net.methanium.veiled.game.items.item.model.ItemCreation;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.model.MatchItem;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemCommitPlannerTest {
    private final UUID match = UUID.randomUUID();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final ItemCustodyService custody = new ItemCustodyService();
    private final ItemService items = new ItemService(match, custody);

    @Test
    void deltasAgreeWithFullProjectionThroughNestedMovesAndConsumption() {
        var oracle = new FullProjection();
        var caseItem = new MatchItem(UUID.randomUUID(), ItemKind.CAMERA_CASE, match, new ItemLocation.Held(alice, 0), 0, 0);
        var camera = new MatchItem(UUID.randomUUID(), ItemKind.CAMERA, match, new ItemLocation.Contained(caseItem.id(), 0), 0, 0);
        var lens = new MatchItem(UUID.randomUUID(), ItemKind.LENS, match, new ItemLocation.Contained(camera.id(), 0), 0, 0);
        var notebook = new MatchItem(UUID.randomUUID(), ItemKind.NOTEBOOK, match, new ItemLocation.Held(bob, 0), 0, 0);

        var creation = List.of(lens, camera, caseItem, notebook);
        compareCommit(oracle, 1, creation, tx -> creation.forEach(tx::create));

        var carriedCase = caseItem.withLocation(notebook.location());
        var swappedNotebook = notebook.withLocation(caseItem.location());
        compareCommit(oracle, 3, List.of(carriedCase, swappedNotebook), tx -> {
            tx.move(caseItem.id(), carriedCase.location());
            tx.move(notebook.id(), swappedNotebook.location());
        });

        var detachedLens = lens.withLocation(new ItemLocation.Cursor(bob, 0));
        var groundCase = carriedCase.withLocation(new ItemLocation.Ground(UUID.randomUUID()));
        compareCommit(oracle, 5, List.of(detachedLens, groundCase), tx -> {
            tx.move(lens.id(), detachedLens.location());
            tx.move(caseItem.id(), groundCase.location());
        });

        var delivery = groundCase.withLocation(new ItemLocation.Delivery(alice));
        compareCommit(oracle, 7, List.of(delivery), tx -> tx.move(caseItem.id(), delivery.location()));
        var heldCase = delivery.withLocation(new ItemLocation.Held(alice, 1));
        compareCommit(oracle, 8, List.of(heldCase), tx -> tx.move(caseItem.id(), heldCase.location()));
        var reattachedLens = detachedLens.withLocation(lens.location());
        compareCommit(oracle, 9, List.of(reattachedLens), tx -> tx.move(lens.id(), lens.location()));

        var consumedCamera = camera.withLocation(new ItemLocation.Consumed());
        compareCommit(oracle, 11, List.of(consumedCamera), tx -> tx.move(camera.id(), consumedCamera.location()));
        assertEquals(Set.of(lens.id()), items.itemsIn(camera.id()));
        assertEquals(List.of(new ItemCustodyService.CustodyEntry(alice, 1, 3),
            new ItemCustodyService.CustodyEntry(bob, 3, 9), new ItemCustodyService.CustodyEntry(alice, 9, 11)),
            custody.history(lens.id()));

        items.rebuildIndexes();
        oracle.verify(11);
    }

    @Test
    void unchangedChildrenRejectAnIncompatibleParentKindOrProjectedCycle() {
        var cameraCase = items.create(ItemKind.CAMERA_CASE, new ItemLocation.Held(alice, 0), 0, 1);
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Contained(cameraCase.id(), 0), 0, 1);
        var lens = items.create(ItemKind.LENS, new ItemLocation.Contained(camera.id(), 0), 0, 1);
        var before = items.snapshot();

        var changeKind = items.beginTransaction();
        changeKind.changeKind(cameraCase.id(), ItemKind.NOTEBOOK);
        assertThrows(IllegalArgumentException.class, () -> items.commit(changeKind, 2));

        var cycle = items.beginTransaction();
        cycle.move(cameraCase.id(), new ItemLocation.Contained(lens.id(), 0));
        assertEquals("Containment cycle", assertThrows(IllegalArgumentException.class, () -> items.commit(cycle, 3)).getMessage());

        assertEquals(before, items.snapshot());
        assertEquals(Set.of(cameraCase.id(), camera.id(), lens.id()), items.itemsHeldBy(alice));
        assertEquals(Set.of(lens.id()), items.itemsIn(camera.id()));
    }

    @Test
    void companionOnlyCommitPreservesItemEpochAndUpdatesDocument() {
        var documents = new DocumentStore();
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);
        var state = documents.createNotebook(notebook.id());
        var detached = documents.detach(state.pageIds().getFirst(), alice);
        var letter = detached.transform(DocumentRecord.Kind.LETTER, alice, bob);
        var earlier = items.beginTransaction();
        earlier.move(notebook.id(), new ItemLocation.Held(bob, 0));

        items.commit(items.beginTransaction(), 2, documents.prepareTransform(detached.revision(), letter));
        assertEquals(letter, documents.require(letter.id()));
        assertEquals(notebook, items.require(notebook.id()));

        items.commit(earlier, 3);
        assertEquals(Set.of(notebook.id()), items.itemsHeldBy(bob));
    }

    @Test
    void plannerWorkDoesNotGrowWithUnrelatedConsumedRecords() {
        var cameraCase = items.create(ItemKind.CAMERA_CASE, new ItemLocation.Held(alice, 0), 0, 1);
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Contained(cameraCase.id(), 0), 0, 1);
        var film = items.create(ItemKind.FILM_BW, new ItemLocation.Contained(camera.id(), 1), 1, 1);

        var baseline = countMove(cameraCase.id());
        items.createBatch(IntStream.range(0, 2_000).mapToObj(i -> new ItemCreation(UUID.randomUUID(),
            ItemKind.NOTEBOOK, new ItemLocation.Consumed(), 0)).toList(), 2);

        assertEquals(2_003, items.snapshot().size());
        assertEquals(baseline, countMove(cameraCase.id()));
        assertEquals(2, baseline.get(ItemCommitPlanner.Work.INDEX_BUCKET));
        assertTrue(baseline.get(ItemCommitPlanner.Work.RECORD_READ) > 0);
        assertTrue(baseline.get(ItemCommitPlanner.Work.ANCESTRY_EDGE) > 0);
        assertEquals(film, items.require(film.id()));
    }

    @Test
    void stagedMovesCheckTheOriginalRevisionAndKeepEachIncrement() {
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);
        var transaction = items.beginTransaction();
        transaction.setUses(notebook.id(), 1);
        var cursor = new ItemLocation.Cursor(alice, 1);
        transaction.apply(new ItemMutation.Move(notebook.id(), cursor, notebook.revision()));
        var destination = new ItemLocation.Held(alice, 1);
        transaction.apply(new ItemMutation.Move(notebook.id(), destination, notebook.revision()));

        items.commit(transaction, 2);

        assertEquals(notebook.withRemainingUses(1).withLocation(cursor).withLocation(destination), items.require(notebook.id()));
        assertEquals(List.of(new ItemCustodyService.CustodyEntry(alice, 1, 2)),
            custody.historyIncludingCurrentHolder(notebook.id(), 2));
    }

    private Map<ItemCommitPlanner.Work, Integer> countMove(UUID id) {
        var counts = new EnumMap<ItemCommitPlanner.Work, Integer>(ItemCommitPlanner.Work.class);
        var transaction = items.beginTransaction();
        transaction.move(id, new ItemLocation.Held(bob, 0));
        var planner = new ItemCommitPlanner(items, work -> counts.merge(work, 1, Integer::sum));
        planner.prepare(transaction.freezeFor(items), 3, null, match, custody, false);
        return counts;
    }

    private void compareCommit(FullProjection oracle, long tick, List<MatchItem> updated, Consumer<ItemTransaction> stage) {
        var transaction = items.beginTransaction();
        stage.accept(transaction);
        oracle.project(updated, tick);
        items.commit(transaction, tick);
        oracle.verify(tick);
    }

    // The oracle intentionally rebuilds the complete state and follows each item's parent chain independently.
    private final class FullProjection {
        private final Map<UUID, ItemCustodyService.CustodyEntry> possessions = new HashMap<>();
        private final Map<UUID, List<ItemCustodyService.CustodyEntry>> released = new HashMap<>();
        private Map<UUID, MatchItem> records = Map.of();
        private final Set<ItemLocation> locations = new HashSet<>();

        void project(List<MatchItem> updates, long tick) {
            var projected = new HashMap<>(records);
            updates.forEach(item -> projected.put(item.id(), item));
            locations.addAll(projected.values().stream().map(MatchItem::location).toList());
            for (var item : projected.values()) {
                UUID id = item.id();
                UUID oldHolder = holder(records.get(id), records);
                UUID newHolder = holder(item, projected);
                if (java.util.Objects.equals(oldHolder, newHolder)) continue;

                var previous = possessions.remove(id);
                if (previous != null) {
                    released.computeIfAbsent(id, ignored -> new ArrayList<>())
                        .add(new ItemCustodyService.CustodyEntry(previous.playerId(), previous.acquiredTick(), tick));
                }
                if (newHolder != null) possessions.put(id, new ItemCustodyService.CustodyEntry(newHolder, tick, tick));
            }

            records = projected;
        }

        void verify(long tick) {
            assertEquals(records, items.snapshot());
            var occupied = new HashMap<ItemLocation, UUID>();
            var held = new HashMap<UUID, Set<UUID>>();
            var contained = new HashMap<UUID, Set<UUID>>();
            var deliveries = new HashSet<UUID>();
            for (var item : records.values()) {
                UUID id = item.id();
                switch (item.location()) {
                    case ItemLocation.Consumed ignored -> {}
                    case ItemLocation.Mail ignored -> {}
                    case ItemLocation.Delivery ignored -> deliveries.add(id);
                    default -> occupied.put(item.location(), id);
                }
                if (item.location() instanceof ItemLocation.Contained child) {
                    contained.computeIfAbsent(child.parentItemId(), ignored -> new HashSet<>()).add(id);
                }
                UUID holder = holder(item, records);
                if (holder != null) held.computeIfAbsent(holder, ignored -> new HashSet<>()).add(id);
                assertEquals(released.getOrDefault(id, List.of()), custody.history(id));

                var timeline = new ArrayList<>(released.getOrDefault(id, List.of()));
                var possession = possessions.get(id);
                if (possession != null) {
                    timeline.add(new ItemCustodyService.CustodyEntry(possession.playerId(), possession.acquiredTick(), tick));
                }
                assertEquals(timeline, custody.historyIncludingCurrentHolder(id, tick));
            }
            for (ItemLocation location : locations) assertEquals(occupied.get(location), items.occupant(location));
            for (UUID id : records.keySet()) assertEquals(contained.getOrDefault(id, Set.of()), items.itemsIn(id));
            for (UUID player : List.of(alice, bob)) assertEquals(held.getOrDefault(player, Set.of()), items.itemsHeldBy(player));
            assertEquals(deliveries, items.pendingDeliveries());
        }

        private UUID holder(MatchItem item, Map<UUID, MatchItem> state) {
            if (item == null) return null;
            return switch (item.location()) {
                case ItemLocation.Held held -> held.playerId();
                case ItemLocation.Cursor cursor -> cursor.playerId();
                case ItemLocation.Contained child -> holder(state.get(child.parentItemId()), state);
                default -> null;
            };
        }
    }
}
