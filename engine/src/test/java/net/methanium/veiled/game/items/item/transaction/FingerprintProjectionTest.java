package net.methanium.veiled.game.items.item.transaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.game.items.item.FingerprintService;
import net.methanium.veiled.game.items.item.ItemApplicationService;
import net.methanium.veiled.game.items.item.ItemPopupCommand;
import net.methanium.veiled.game.items.item.ItemPopupCommand.TargetAuthorization;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.model.ItemOperationResult;
import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.state.MatchPhase;
import org.junit.jupiter.api.Test;

class FingerprintProjectionTest {
    private final ItemCustodyService custody = new ItemCustodyService();
    private final ItemService items = new ItemService(UUID.randomUUID(), custody);

    @Test
    void committedTransfersAndRebuildMatchTheOrderedScanAndSeededSelection() {
        var holders = IntStream.range(1, 18).mapToObj(id -> new UUID(0, id)).toList();
        long tick = -200;
        var item = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(holders.get(5), 0), 0, tick);

        for (int step = 0; step < 144; step++) {
            int holder = step == 143 ? 16 : step * 7 % 16;
            tick += step > 0 && step % 17 == 0 ? 1_000_000_000L + step : step % 23;
            items.moveFromSystem(item.id(), new ItemLocation.Held(holders.get(holder), 0), tick);
            for (long offset : new long[] {-1, 0, 1, 11, 12, 5999, 6000, 6001, 2_000_000_000L}) {
                assertMatchesScan(item.id(), tick + offset, step);
            }
        }

        assertEquals(holders.get(16), new ArrayList<>(custody.fingerprintWeights(item.id(), tick).keySet()).getLast());
        items.rebuildIndexes();
        assertMatchesScan(item.id(), tick + 12, 5);
    }

    @Test
    void investigationPreservesSignedTickSubtractionAtTheOverflowBoundary() {
        var holder = new UUID(0, 6);
        var item = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(holder, 0), 0, Long.MAX_VALUE);
        items.moveFromSystem(item.id(), new ItemLocation.Ground(UUID.randomUUID()), Long.MIN_VALUE);

        assertEquals(Map.of(holder, 1L), custody.fingerprintWeights(item.id(), -1));
        assertEquals(Map.of(holder, 501L), custody.fingerprintWeights(item.id(), 0));
        assertMatchesScan(item.id(), Long.MAX_VALUE, 9);
    }

    @Test
    void aRejectedWorldMoveLeavesHistoryAndTheFingerprintProjectionUntouched() {
        var alice = new UUID(0, 9);
        var bob = new UUID(0, 4);
        var item = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 0);
        var held = items.moveFromSystem(item.id(), new ItemLocation.Held(bob, 0), 12);
        var previousWeights = custody.fingerprintWeights(item.id(), 70);
        var previousHistory = custody.history(item.id());

        var drop = new ItemMutation.Move(item.id(), new ItemLocation.Ground(UUID.randomUUID()), held.revision());
        assertFalse(items.commitWorldMove(drop, 35, () -> false));

        assertEquals(held, items.require(item.id()));
        assertEquals(previousHistory, custody.history(item.id()));
        assertEquals(previousWeights, custody.fingerprintWeights(item.id(), 70));
        assertMatchesScan(item.id(), 70, 7);
    }

    @Test
    void inspectionUsesCommittedCustodyAndReplayDoesNotConsumePowderOrDrawAgain() {
        var actor = new UUID(0, 11);
        var priorHolder = new UUID(0, 3);
        var target = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(priorHolder, 0), 0, 10);
        var held = items.moveFromSystem(target.id(), new ItemLocation.Held(actor, 0), 21);
        var powder = items.create(ItemKind.FINGERPRINT_POWDER, new ItemLocation.Held(actor, 1), 1, 22);
        var random = new GameRandom(23);
        var oracleRandom = new GameRandom(23);
        var operations = new ItemApplicationService(items, null, null, null, null, new FingerprintService(custody, random), null);
        var authorization = new TargetAuthorization(actor, held.matchId(), held.id(), held.revision(), held.location(),
            TargetAuthorization.Route.INVENTORY);
        var context = new ItemPopupCommand.Context(MatchPhase.FREE_DAY, 0, 26, Set.of(actor), null, authorization);
        var command = new ItemPopupCommand.Inspect(powder.id(), held.id(), held.revision());
        UUID request = ItemRequestIds.create();

        var result = operations.applyPopup(actor, request, command, () -> context);
        assertEquals(ItemOperationResult.success(select(scan(held.id(), context.tick()), oracleRandom)), result);
        var consumed = items.require(powder.id());
        assertEquals(new ItemLocation.Consumed(), consumed.location());
        assertEquals(0, consumed.remainingUses());
        assertEquals(result, operations.applyPopup(actor, request, command, () -> {
            throw new AssertionError("Recorded inspection must not request fresh context");
        }));
        assertEquals(consumed, items.require(powder.id()));
        assertEquals(oracleRandom.nextLong(), random.nextLong());
    }

    private void assertMatchesScan(UUID itemId, long tick, long seed) {
        var expected = scan(itemId, tick);
        var actual = custody.fingerprintWeights(itemId, tick);
        assertEquals(List.copyOf(expected.entrySet()), List.copyOf(actual.entrySet()), "Weights at tick " + tick);

        var oracleRandom = new GameRandom(seed);
        var random = new GameRandom(seed);
        assertEquals(select(expected, oracleRandom), new FingerprintService(custody, random).investigate(itemId, tick));
        assertEquals(oracleRandom.nextLong(), random.nextLong());
    }

    private Map<UUID, Long> scan(UUID itemId, long tick) {
        Map<UUID, Long> result = new LinkedHashMap<>();
        for (var entry : custody.historyIncludingCurrentHolder(itemId, tick)) {
            long duration = Math.max(1, entry.releasedTick() - entry.acquiredTick());
            long age = Math.max(0, tick - entry.releasedTick());
            long recency = Math.max(0, 6000 - Math.min(6000, age)) / 12;
            long weight = Math.min(1_000_000_000L, Math.min(999_999_500L, duration) + recency);
            result.merge(entry.playerId(), weight, Math::max);
        }
        return result;
    }

    private static List<UUID> select(Map<UUID, Long> weights, GameRandom random) {
        var remaining = new ArrayList<>(weights.entrySet());
        List<UUID> picked = new ArrayList<>();
        int picks = Math.min(3, remaining.size());
        for (int draw = 0; draw < picks; draw++) {
            long total = remaining.stream().mapToLong(Map.Entry::getValue).sum();
            long ticket = random.betweenInclusive(1, total);
            int index = 0;
            while (ticket > remaining.get(index).getValue()) {
                ticket -= remaining.get(index).getValue();
                index++;
            }
            picked.add(remaining.remove(index).getKey());
        }
        return picked;
    }
}
