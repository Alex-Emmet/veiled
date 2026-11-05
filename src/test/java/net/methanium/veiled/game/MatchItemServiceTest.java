package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import net.methanium.veiled.game.item.ItemCustodyService;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.item.ItemService;
import net.methanium.veiled.game.item.ItemMutation;
import net.methanium.veiled.game.item.ItemApplicationService;
import org.junit.jupiter.api.Test;

class MatchItemServiceTest {
    @Test
    void lensDefinitionsHaveIndependentStableIdentitiesAndRanges() {
        var definitions = new net.methanium.veiled.game.item.ItemDefinitionRegistry();

        assertEquals(28, definitions.require("veiled:lens_standard").minimumFocalLengthMm());
        assertEquals(50, definitions.require("veiled:lens_standard").maximumFocalLengthMm());
        assertEquals(50, definitions.require("veiled:lens_telephoto").minimumFocalLengthMm());
        assertEquals(100, definitions.require("veiled:lens_telephoto").maximumFocalLengthMm());
        assertEquals(100, definitions.require("veiled:lens_long").minimumFocalLengthMm());
        assertEquals(200, definitions.require("veiled:lens_long").maximumFocalLengthMm());
        assertEquals("veiled:lens_standard", definitions.require(ItemKind.LENS).id());
    }

    @Test
    void custodyTracksActualPlayerTransfersAndContainedPaper() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        ItemCustodyService custody = new ItemCustodyService();
        ItemService items = new ItemService(match, custody);
        var folder = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(alice, 0), 0, 1);
        var page = items.create(ItemKind.TORN_PAGE, new ItemLocation.Contained(folder.id(), 0), 0, 2);

        items.transfer(alice, folder.id(), new ItemLocation.Held(bob, 0), 5);

        assertEquals(alice, custody.history(page.id()).getFirst().playerId());
        assertEquals(bob, custody.historyIncludingCurrentHolder(page.id(), 6).getLast().playerId());
        assertEquals(1, custody.history(page.id()).size());
    }

    @Test
    void rejectsContainmentCyclesAndIncompatibleContents() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(alice, 0), 0, 1);
        var lens = items.create(ItemKind.LENS, new ItemLocation.Held(alice, 1), 0, 1);
        items.transfer(alice, lens.id(), new ItemLocation.Contained(camera.id(), 0), 2);

        assertThrows(IllegalArgumentException.class,
            () -> items.transfer(alice, camera.id(), new ItemLocation.Contained(lens.id(), 0), 3));
        assertThrows(IllegalArgumentException.class,
            () -> items.create(ItemKind.CAMERA, new ItemLocation.Contained(camera.id(), 2), 0, 3));
    }

    @Test
    void fingerprintsOnlySelectDistinctRecordedHolders() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        ItemCustodyService custody = new ItemCustodyService();
        ItemService items = new ItemService(match, custody);
        var item = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);
        items.transfer(alice, item.id(), new ItemLocation.Held(bob, 0), 10);
        var fingerprints = new net.methanium.veiled.game.item.FingerprintService(custody,
            new GameRandom(RandomDomain.FORENSICS.seed(3)));

        var result = fingerprints.investigate(item.id(), 20);

        assertEquals(2, result.size());
        assertEquals(2, result.stream().distinct().count());
        org.junit.jupiter.api.Assertions.assertTrue(java.util.Set.of(alice, bob).containsAll(result));
    }

    @Test
    void swapsOccupiedSlotsAsOneTransactionWithoutCustodyChanges() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemCustodyService custody = new ItemCustodyService();
        ItemService items = new ItemService(match, custody);
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(alice, 0), 0, 1);
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 1), 0, 1);

        items.apply(java.util.List.of(
            new ItemMutation.Move(camera.id(), new ItemLocation.Held(alice, 1)),
            new ItemMutation.Move(notebook.id(), new ItemLocation.Held(alice, 0))), 2);

        assertEquals(new ItemLocation.Held(alice, 1), items.require(camera.id()).location());
        assertEquals(new ItemLocation.Held(alice, 0), items.require(notebook.id()).location());
        assertEquals(0, custody.history(camera.id()).size());
        assertEquals(0, custody.history(notebook.id()).size());
    }

    @Test
    void groundTransfersIncrementRevisionsAndRecordTheNewHolder() {
        UUID match = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID entity = UUID.randomUUID();
        ItemCustodyService custody = new ItemCustodyService();
        ItemService items = new ItemService(match, custody);
        var item = items.create(ItemKind.PHOTOGRAPH, new ItemLocation.Ground(entity), 0, 1);

        items.apply(java.util.List.of(new ItemMutation.Move(item.id(), new ItemLocation.Held(player, 0),
            item.revision())), 2);
        var held = items.require(item.id());

        assertEquals(1, held.revision());
        assertEquals(player, custody.historyIncludingCurrentHolder(item.id(), 2).getLast().playerId());

        items.apply(java.util.List.of(new ItemMutation.Move(held.id(), new ItemLocation.Ground(UUID.randomUUID()),
            held.revision())), 3);
        assertEquals(2, items.require(item.id()).revision());
        assertEquals(player, custody.historyIncludingCurrentHolder(item.id(), 3).getLast().playerId());
    }

    @Test
    void rejectedBatchLeavesEveryItemUnchanged() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemCustodyService custody = new ItemCustodyService();
        ItemService items = new ItemService(match, custody);
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(alice, 0), 0, 1);
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 1), 0, 1);
        var beforeCamera = items.require(camera.id());
        var beforeNotebook = items.require(notebook.id());

        assertThrows(IllegalStateException.class, () -> items.apply(java.util.List.of(
            new ItemMutation.Move(camera.id(), new ItemLocation.Held(alice, 2)),
            new ItemMutation.Move(notebook.id(), new ItemLocation.Held(alice, 2))), 5));

        assertEquals(beforeCamera, items.require(camera.id()));
        assertEquals(beforeNotebook, items.require(notebook.id()));
        assertEquals(0, custody.history(camera.id()).size());
        assertEquals(0, custody.history(notebook.id()).size());
    }

    @Test
    void rejectedCreateAndMutationBatchLeavesBothSidesUnchanged() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);
        UUID newItemId = UUID.randomUUID();

        assertThrows(IllegalStateException.class, () -> items.applyAndCreate(java.util.List.of(
                new ItemMutation.Move(notebook.id(), new ItemLocation.Held(alice, 1))),
            java.util.List.of(
                new net.methanium.veiled.game.item.ItemCreation(newItemId, ItemKind.SEAL,
                    new ItemLocation.Held(alice, 1), 0)), 2));

        assertEquals(new ItemLocation.Held(alice, 0), items.require(notebook.id()).location());
        assertThrows(IllegalArgumentException.class, () -> items.require(newItemId));
    }

    @Test
    void failedCompanionCommitDoesNotCommitItemChanges() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);

        assertThrows(IllegalStateException.class, () -> items.applyAndCreate(java.util.List.of(
                new ItemMutation.Move(notebook.id(), new ItemLocation.Held(alice, 1))),
            java.util.List.of(), 2, () -> { throw new IllegalStateException("stale document"); }));

        assertEquals(new ItemLocation.Held(alice, 0), items.require(notebook.id()).location());
    }

    @Test
    void repeatedMoveRequestReturnsTheCommittedResult() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);
        ItemApplicationService operations = new ItemApplicationService(items);
        UUID requestId = UUID.randomUUID();
        var move = new ItemMutation.Move(notebook.id(), new ItemLocation.Held(alice, 1));

        var first = operations.moveItems(alice, requestId, java.util.List.of(move), 2);
        var repeated = operations.moveItems(alice, requestId, java.util.List.of(move), 3);

        assertEquals(first, repeated);
        assertEquals(new ItemLocation.Held(alice, 1), items.require(notebook.id()).location());
        assertEquals(1, items.require(notebook.id()).revision());
    }

    @Test
    void reusingMoveRequestIdForDifferentCommandIsRejected() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);
        ItemApplicationService operations = new ItemApplicationService(items);
        UUID requestId = UUID.randomUUID();

        var first = operations.moveItems(alice, requestId,
            java.util.List.of(new ItemMutation.Move(notebook.id(), new ItemLocation.Held(alice, 1))), 2);
        var reused = operations.moveItems(alice, requestId,
            java.util.List.of(new ItemMutation.Move(notebook.id(), new ItemLocation.Held(alice, 2))), 3);

        assertEquals(net.methanium.veiled.game.item.ItemOperationResult.Status.SUCCEEDED, first.status());
        assertEquals(net.methanium.veiled.game.item.ItemOperationResult.ItemError.INVALID_TARGET, reused.error());
        assertEquals(new ItemLocation.Held(alice, 1), items.require(notebook.id()).location());
    }

    @Test
    void containerDefinitionsConstrainSlotsAndCategories() {
        var containers = new net.methanium.veiled.game.item.ItemContainerService();

        assertEquals(true, containers.accepts(ItemKind.CAMERA, 0, ItemKind.LENS));
        assertEquals(false, containers.accepts(ItemKind.CAMERA, 0, ItemKind.FILM_COLOR));
        assertEquals(true, containers.accepts(ItemKind.DOCUMENT_FOLDER, 29, ItemKind.PHOTOGRAPH));
        assertEquals(false, containers.accepts(ItemKind.DOCUMENT_FOLDER, 30, ItemKind.TORN_PAGE));
        assertEquals(true, containers.accepts(ItemKind.CAMERA_CASE, 0, ItemKind.CAMERA));
        assertEquals(true, containers.accepts(ItemKind.CAMERA_CASE, 3, ItemKind.CAMERA));
        assertEquals(false, containers.accepts(ItemKind.CAMERA_CASE, 0, ItemKind.FILM_COLOR));
        assertEquals(false, containers.accepts(ItemKind.CAMERA_CASE, 4, ItemKind.CAMERA));
        var caseDefinition = new net.methanium.veiled.game.item.ItemDefinitionRegistry()
            .require("veiled:camera_case");
        assertEquals(4, caseDefinition.popup().cells().size());

        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var cameraCase = items.create(ItemKind.CAMERA_CASE, new ItemLocation.Held(alice, 0), 0, 1);
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(alice, 1), 0, 1);
        items.transfer(alice, camera.id(), new ItemLocation.Contained(cameraCase.id(), 0), 1);
        assertEquals(new ItemLocation.Contained(cameraCase.id(), 0), items.require(camera.id()).location());
    }

    @Test
    void staleRevisionRejectsTheWholeBatch() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);
        items.transfer(alice, notebook.id(), new ItemLocation.Held(alice, 1), 2);
        var before = items.require(notebook.id());

        assertThrows(net.methanium.veiled.game.item.StaleItemRevisionException.class,
            () -> items.apply(java.util.List.of(new ItemMutation.Move(notebook.id(),
                new ItemLocation.Held(alice, 2), 0)), 3));
        assertEquals(before, items.require(notebook.id()));
    }

    @Test
    void containerSlotSwapIsAtomicAndRejectsStaleOrIncompatibleClicks() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var folder = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(alice, 0), 0, 1);
        var page = items.create(ItemKind.TORN_PAGE, new ItemLocation.Held(alice, 1), 0, 1);
        var letter = items.create(ItemKind.LETTER, new ItemLocation.Contained(folder.id(), 0), 0, 1);
        ItemApplicationService operations = new ItemApplicationService(items);

        var result = operations.clickContainerSlot(alice, UUID.randomUUID(), folder.id(), 0, 1, page.id(),
            folder.revision(), page.revision(), 2);

        assertEquals(net.methanium.veiled.game.item.ItemOperationResult.Status.SUCCEEDED, result.status());
        assertEquals(new ItemLocation.Contained(folder.id(), 0), items.require(page.id()).location());
        assertEquals(new ItemLocation.Held(alice, 1), items.require(letter.id()).location());
        var stale = operations.clickContainerSlot(alice, UUID.randomUUID(), folder.id(), 0, 1, null,
            folder.revision() + 1, -1, 3);
        assertEquals(net.methanium.veiled.game.item.ItemKind.LETTER, items.require(letter.id()).kind());
        assertEquals(net.methanium.veiled.game.item.ItemOperationResult.ItemError.STALE_REVISION, stale.error());
    }

    @Test
    void folderPagesCoverAllThirtySlotsWithoutOverlap() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var folder = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(alice, 0), 0, 1);
        var containers = items.containers();

        var first = containers.page(items, folder.id(), 0, 6);
        var last = containers.page(items, folder.id(), 4, 6);

        assertEquals(5, first.pageCount());
        assertEquals(6, first.slots().size());
        assertEquals(0, first.slots().getFirst().slot());
        assertEquals(29, last.slots().getLast().slot());
        assertThrows(IllegalArgumentException.class, () -> containers.page(items, folder.id(), 5, 6));
    }

    @Test
    void cursorTransferPreservesIdentityAndNestedCustodyUntilSettled() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemCustodyService custody = new ItemCustodyService();
        ItemService items = new ItemService(match, custody);
        var folder = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(alice, 0), 0, 1);
        var letter = items.create(ItemKind.LETTER, new ItemLocation.Contained(folder.id(), 7), 0, 1);
        UUID identity = letter.id();

        items.transfer(alice, letter.id(), new ItemLocation.Cursor(alice, 42), 2);
        assertEquals(identity, items.require(identity).id());
        org.junit.jupiter.api.Assertions.assertTrue(items.itemsHeldBy(alice).contains(identity));
        assertEquals(new ItemLocation.Cursor(alice, 42), items.require(identity).location());

        items.transfer(alice, identity, new ItemLocation.Contained(folder.id(), 7), 3);

        assertEquals(identity, items.containers().itemAt(items, folder.id(), 7));
        assertEquals(0, custody.history(identity).size());
    }

    @Test
    void basicContainerClickRetriesUseStableRequestFingerprint() {
        UUID match = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        ItemService items = new ItemService(match, new ItemCustodyService());
        var folder = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(alice, 0), 0, 1);
        var page = items.create(ItemKind.TORN_PAGE, new ItemLocation.Held(alice, 1), 0, 1);
        ItemApplicationService operations = new ItemApplicationService(items);
        UUID requestId = UUID.randomUUID();

        var first = operations.clickContainerSlot(alice, requestId, folder.id(), 0, 1, page.id(),
            folder.revision(), page.revision(), 2);
        var retry = operations.clickContainerSlot(alice, requestId, folder.id(), 0, 1, page.id(),
            folder.revision(), page.revision(), 3);

        assertEquals(first, retry);
        assertEquals(new ItemLocation.Contained(folder.id(), 0), items.require(page.id()).location());
    }
}
