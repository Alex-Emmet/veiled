package net.methanium.veiled.network.receiver.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.game.items.item.ItemApplicationService;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemOperationResult;
import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class LanternTransactionTest {
    private final UUID match = UUID.randomUUID();
    private final UUID player = UUID.randomUUID();
    private final ItemLocation.Held hand = new ItemLocation.Held(player, 0);
    private final ItemLocation.Placed placed = new ItemLocation.Placed("minecraft:overworld", 0, 0, 0);
    private final ItemCustodyService custody = new ItemCustodyService();
    private final ItemService items = new ItemService(match, custody);
    private final ItemApplicationService operations = new ItemApplicationService(items);

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void rejectedPlacementKeepsTheItemRevisionAndReplaysRejection() {
        var item = items.create(ItemKind.LANTERN, hand, 0, 1);
        var request = UUID.randomUUID();
        var air = Blocks.AIR.defaultBlockState();
        var lantern = Blocks.LANTERN.defaultBlockState();
        var state = new AtomicReference<>(air);
        var block = new PlacedItemNetworking.BlockChange(air, lantern, state::get, ignored -> false);

        var rejected = operations.movePlaced(player, request, item.id(), hand, placed, item.revision(), 2, block);

        assertEquals(ItemOperationResult.Status.REJECTED, rejected.status());
        assertEquals(item, items.require(item.id()));
        assertEquals(item.id(), items.occupant(hand));
        assertNull(items.occupant(placed));
        assertSame(air, state.get());
        assertEquals(0, custody.history(item.id()).size());
        assertEquals(rejected, operations.movePlaced(player, request, item.id(), hand, placed,
            item.revision(), 2, () -> fail("A recorded result must replay without changing the block")));

        var accepted = operations.movePlaced(player, UUID.randomUUID(), item.id(), hand, placed,
            item.revision(), 3, new PlacedItemNetworking.BlockChange(air, lantern, state::get, next -> {
                state.set(next);
                return true;
            }));
        assertEquals(ItemOperationResult.Status.SUCCEEDED, accepted.status());
        assertSame(lantern, state.get());
        assertEquals(placed, items.require(item.id()).location());
        assertEquals(item.revision() + 1, items.require(item.id()).revision());
        assertEquals(1, custody.history(item.id()).size());
    }

    @Test
    void throwingBlockRemovalRestoresTheBlockAndRejectsPickup() {
        var item = items.create(ItemKind.LANTERN, placed, 0, 1);
        var air = Blocks.AIR.defaultBlockState();
        var lantern = Blocks.LANTERN.defaultBlockState();
        var state = new AtomicReference<>(lantern);
        var block = new PlacedItemNetworking.BlockChange(lantern, air, state::get, next -> {
            state.set(next);
            if (next == air) throw new IllegalStateException("Injected removal failure after block write");
            return true;
        });

        var rejected = operations.movePlaced(player, UUID.randomUUID(), item.id(), placed, hand, item.revision(), 2, block);

        assertEquals(ItemOperationResult.Status.REJECTED, rejected.status());
        assertSame(lantern, state.get());
        assertEquals(item, items.require(item.id()));
        assertEquals(item.id(), items.occupant(placed));
        assertNull(items.occupant(hand));
    }

    @Test
    void stalePickupNeverStartsTheBlockChange() {
        var item = items.create(ItemKind.LANTERN, placed, 0, 1);

        var rejected = operations.movePlaced(player, UUID.randomUUID(), item.id(), placed, hand, item.revision() + 1, 2,
            () -> fail("A failed retrieval must not remove the block"));

        assertEquals(ItemOperationResult.ItemError.STALE_REVISION, rejected.error());
        assertEquals(item, items.require(item.id()));
        assertEquals(item.id(), items.occupant(placed));
        assertNull(items.occupant(hand));
    }

    @Test
    void wedgeRemovalWithAnOccupiedSlotKeepsThePlacementAndNeverTouchesTheWorld() {
        var face = new ItemLocation.Placed("minecraft:overworld", 0, 0, 0, ItemLocation.Face.WEST);
        var wedge = items.create(ItemKind.DOOR_WEDGE, face, 0, 1);
        items.create(ItemKind.NOTEBOOK, hand, 0, 1);
        var result = operations.movePlaced(player, UUID.randomUUID(), wedge.id(), face, hand, wedge.revision(), 2,
            () -> fail("An occupied slot must reject before releasing the wedge"));

        assertEquals(ItemOperationResult.ItemError.SLOT_OCCUPIED, result.error());
        assertEquals(wedge, items.require(wedge.id()));
        assertEquals(wedge.id(), items.occupant(face));
        assertThrows(IllegalArgumentException.class, () -> items.moveFromSystem(wedge.id(),
            new ItemLocation.Held(player, 1), 2));
    }

    @Test
    void failedRestorationFaultsTheCommitWithoutRecordingSuccess() {
        var item = items.create(ItemKind.LANTERN, placed, 0, 1);
        var air = Blocks.AIR.defaultBlockState();
        var lantern = Blocks.LANTERN.defaultBlockState();
        var state = new AtomicReference<BlockState>(lantern);
        var failure = new IllegalArgumentException("Injected removal failure after block write");
        var request = UUID.randomUUID();
        var block = new PlacedItemNetworking.BlockChange(lantern, air, state::get, next -> {
            if (next == lantern) return false;
            state.set(next);
            throw failure;
        });

        var fault = assertThrows(ItemCommitFailureException.class, () ->
            operations.movePlaced(player, request, item.id(), placed, hand, item.revision(), 2, block));

        assertSame(failure, fault.getCause().getCause());
        assertSame(air, state.get());
        assertEquals(item, items.snapshot().get(item.id()));
        assertThrows(ItemCommitFailureException.class, () ->
            operations.movePlaced(player, request, item.id(), placed, hand, item.revision(), 2,
                () -> fail("The faulted store must block another attempt")));
    }
}
