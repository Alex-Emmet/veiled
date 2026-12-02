package net.methanium.veiled.game.item;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.session.random.*;

import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.random.RandomDomain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.ItemApplicationService;
import org.junit.jupiter.api.Test;

class MatchItemServiceTest {
    @Test
    void lensDefinitionsHaveIndependentStableIdentitiesAndRanges() {
        var definitions = net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry.standard();

        assertEquals(28, definitions.require("veiled:lens_standard").minimumFocalLengthMm());
        assertEquals(50, definitions.require("veiled:lens_standard").maximumFocalLengthMm());
        assertEquals(50, definitions.require("veiled:lens_telephoto").minimumFocalLengthMm());
        assertEquals(100, definitions.require("veiled:lens_telephoto").maximumFocalLengthMm());
        assertEquals(100, definitions.require("veiled:lens_long").minimumFocalLengthMm());
        assertEquals(200, definitions.require("veiled:lens_long").maximumFocalLengthMm());
        assertEquals("veiled:lens_standard", definitions.require(ItemKind.LENS).id());
    }

    @Test
    void zeroUseCreationDefaultsFilmButKeepsToolsEmpty() {
        var fixture = ItemFixture.create();
        var holder = new ItemLocation.Held(fixture.actor(), 0);
        assertEquals(20, fixture.items().create(ItemKind.FILM_BW, holder, 0, 1).remainingUses());
        assertEquals(20, fixture.items().create(UUID.randomUUID(), "veiled:film_color",
            new ItemLocation.Held(fixture.actor(), 1), 0, 1).remainingUses());
        assertEquals(3, fixture.items().create(ItemKind.FILM_BW, new ItemLocation.Held(fixture.actor(), 2), 3, 1).remainingUses());
        assertEquals(0, fixture.items().create(ItemKind.CROWBAR, new ItemLocation.Held(fixture.actor(), 3), 0, 1).remainingUses());
        assertEquals(0, fixture.items().create(UUID.randomUUID(), "veiled:lockpick",
            new ItemLocation.Held(fixture.actor(), 4), 0, 1).remainingUses());
        assertEquals(1, fixture.items().create(ItemKind.FINGERPRINT_POWDER, new ItemLocation.Held(fixture.actor(), 5), 1, 1)
            .remainingUses());
    }

    @Test
    void observerReferenceIsFixedToItsHolderUntilRetirement() {
        UUID player = UUID.randomUUID();
        var items = new ItemService(UUID.randomUUID(), new ItemCustodyService());
        assertThrows(IllegalArgumentException.class, () -> items.create(UUID.randomUUID(), "veiled:grimoire",
            new ItemLocation.Cursor(player, 1), 0, 0));
        var item = items.create(UUID.randomUUID(), "veiled:grimoire", new ItemLocation.Held(player, 0), 0, 1);
        var transaction = items.beginTransaction();
        transaction.move(item.id(), new ItemLocation.Held(player, 1));
        assertThrows(IllegalArgumentException.class, () -> items.commit(transaction, 2,
            companion(() -> fail("Invalid reference reached companion validation"), () -> fail("Companion applied"))));
        assertThrows(IllegalArgumentException.class, () -> items.changeKind(player, item.id(), ItemKind.NOTEBOOK));
        items.moveFromSystem(item.id(), new ItemLocation.Consumed(), 3);
        assertEquals(ItemKind.GRIMOIRE, items.require(item.id()).kind());
        assertNull(items.occupant(item.location()));
        assertEquals(Set.of(), items.itemsHeldBy(player));
        assertThrows(IllegalArgumentException.class,
            () -> items.moveFromSystem(item.id(), new ItemLocation.Held(player, 0), 4));
    }

    @Test
    void custodyTracksActualPlayerTransfersAndContainedPaper() {
        var fixture = ItemFixture.create();
        UUID alice = fixture.actor();
        UUID bob = UUID.randomUUID();
        ItemCustodyService custody = fixture.custody();
        ItemService items = fixture.items();
        var folder = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(alice, 0), 0, 1);
        var page = items.create(ItemKind.TORN_PAGE, new ItemLocation.Contained(folder.id(), 0), 0, 2);

        items.transfer(alice, folder.id(), new ItemLocation.Held(bob, 0), 5);

        assertEquals(alice, custody.history(page.id()).getFirst().playerId());
        assertEquals(bob, custody.historyIncludingCurrentHolder(page.id(), 6).getLast().playerId());
        assertEquals(1, custody.history(page.id()).size());
    }

    @Test
    void rejectsContainmentCyclesAndIncompatibleContents() {
        var fixture = ItemFixture.create();
        var camera = fixture.items().create(ItemKind.CAMERA, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var lens = fixture.items().create(ItemKind.LENS, new ItemLocation.Held(fixture.actor(), 1), 0, 1);
        fixture.items().transfer(fixture.actor(), lens.id(), new ItemLocation.Contained(camera.id(), 0), 2);

        assertThrows(IllegalArgumentException.class,
            () -> fixture.items().transfer(fixture.actor(), camera.id(), new ItemLocation.Contained(lens.id(), 0), 3));
        assertThrows(IllegalArgumentException.class,
            () -> fixture.items().create(ItemKind.CAMERA, new ItemLocation.Contained(camera.id(), 2), 0, 3));
    }

    @Test
    void fingerprintsOnlySelectDistinctRecordedHolders() {
        var fixture = ItemFixture.create();
        UUID alice = fixture.actor();
        UUID bob = UUID.randomUUID();
        ItemCustodyService custody = fixture.custody();
        ItemService items = fixture.items();
        var item = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(alice, 0), 0, 1);
        items.transfer(alice, item.id(), new ItemLocation.Held(bob, 0), 10);
        var fingerprints = new net.methanium.veiled.game.items.item.FingerprintService(custody,
            new GameRandom(RandomDomain.FORENSICS.seed(3)));

        var result = fingerprints.investigate(item.id(), 20);

        assertEquals(2, result.size());
        assertEquals(2, result.stream().distinct().count());
        org.junit.jupiter.api.Assertions.assertTrue(java.util.Set.of(alice, bob).containsAll(result));
    }

    @Test
    void swapsOccupiedSlotsAsOneTransactionWithoutCustodyChanges() {
        var fixture = ItemFixture.create();
        var camera = fixture.items().create(ItemKind.CAMERA, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var notebook = fixture.items().create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 1), 0, 1);

        fixture.items().apply(java.util.List.of(
            new ItemMutation.Move(camera.id(), new ItemLocation.Held(fixture.actor(), 1)),
            new ItemMutation.Move(notebook.id(), new ItemLocation.Held(fixture.actor(), 0))), 2);

        assertEquals(new ItemLocation.Held(fixture.actor(), 1), fixture.items().require(camera.id()).location());
        assertEquals(new ItemLocation.Held(fixture.actor(), 0), fixture.items().require(notebook.id()).location());
        assertEquals(0, fixture.custody().history(camera.id()).size());
        assertEquals(0, fixture.custody().history(notebook.id()).size());
        assertEquals(List.of(new ItemCustodyService.CustodyEntry(fixture.actor(), 1, 2)),
            fixture.custody().historyIncludingCurrentHolder(camera.id(), 2));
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
        var fixture = ItemFixture.create();
        var camera = fixture.items().create(ItemKind.CAMERA, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var notebook = fixture.items().create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 1), 0, 1);
        var beforeCamera = fixture.items().require(camera.id());
        var beforeNotebook = fixture.items().require(notebook.id());

        assertThrows(IllegalStateException.class, () -> fixture.items().apply(java.util.List.of(
            new ItemMutation.Move(camera.id(), new ItemLocation.Held(fixture.actor(), 2)),
            new ItemMutation.Move(notebook.id(), new ItemLocation.Held(fixture.actor(), 2))), 5));

        assertEquals(beforeCamera, fixture.items().require(camera.id()));
        assertEquals(beforeNotebook, fixture.items().require(notebook.id()));
        assertEquals(0, fixture.custody().history(camera.id()).size());
        assertEquals(0, fixture.custody().history(notebook.id()).size());
    }

    @Test
    void rejectedCreateAndMutationBatchLeavesBothSidesUnchanged() {
        var fixture = ItemFixture.create();
        var notebook = fixture.items().create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        UUID newItemId = UUID.randomUUID();

        assertThrows(IllegalStateException.class, () -> fixture.items().applyAndCreate(java.util.List.of(
                new ItemMutation.Move(notebook.id(), new ItemLocation.Held(fixture.actor(), 1))),
            java.util.List.of(
                new net.methanium.veiled.game.items.item.model.ItemCreation(newItemId, ItemKind.SEAL,
                    new ItemLocation.Held(fixture.actor(), 1), 0)), 2));

        assertEquals(new ItemLocation.Held(fixture.actor(), 0), fixture.items().require(notebook.id()).location());
        assertThrows(IllegalArgumentException.class, () -> fixture.items().require(newItemId));
    }

    @Test
    void failedCompanionCommitDoesNotCommitItemChanges() {
        var fixture = ItemFixture.create();
        var items = fixture.items();
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var transaction = items.beginTransaction();
        var destination = new ItemLocation.Held(UUID.randomUUID(), 0);
        transaction.move(notebook.id(), destination);

        assertThrows(IllegalStateException.class, () -> items.commit(transaction, 2, companion(
            () -> { throw new IllegalStateException("stale document"); }, () -> fail("Rejected companion applied"))));

        assertEquals(notebook, items.require(notebook.id()));
        assertEquals(notebook.id(), items.occupant(notebook.location()));
        assertNull(items.occupant(destination));
        assertEquals(Set.of(notebook.id()), items.itemsHeldBy(fixture.actor()));
        assertEquals(List.of(), fixture.custody().history(notebook.id()));
        assertThrows(IllegalStateException.class, () -> items.commit(transaction, 3));
        items.moveFromSystem(notebook.id(), destination, 4);
    }

    @Test
    void rejectsTransactionsOwnedByAnotherStore() {
        var fixture = ItemFixture.create();
        var other = new ItemService(fixture.match(), new ItemCustodyService());
        var transaction = fixture.items().beginTransaction();

        assertThrows(IllegalArgumentException.class, () -> other.commit(transaction, 1));
        fixture.items().commit(transaction, 1);
    }

    @Test
    void unrelatedMutationRejectsTheOlderTransaction() {
        var fixture = ItemFixture.create();
        var items = fixture.items();
        var first = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var other = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 1), 0, 1);
        var transaction = items.beginTransaction();
        transaction.move(first.id(), new ItemLocation.Held(fixture.actor(), 2));
        items.moveFromSystem(other.id(), new ItemLocation.Held(fixture.actor(), 3), 2);

        assertThrows(IllegalStateException.class, () -> transaction.require(first.id()));
        assertThrows(IllegalStateException.class, () -> items.commit(transaction, 3));
        assertEquals(first, items.require(first.id()));
    }

    @Test
    void companionCannotReenterWithAnAlreadyOpenTransaction() {
        var fixture = ItemFixture.create();
        var items = fixture.items();
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var outer = items.beginTransaction();
        var inner = items.beginTransaction();
        outer.move(notebook.id(), new ItemLocation.Held(fixture.actor(), 1));
        inner.move(notebook.id(), new ItemLocation.Held(fixture.actor(), 2));

        var failure = assertThrows(IllegalStateException.class, () -> items.commit(outer, 2, companion(
            () -> items.commit(inner, 2), () -> fail("Reentrant commit reached publication"))));
        assertEquals("Reentrant item commit", failure.getMessage());
        assertEquals(notebook, items.require(notebook.id()));

        items.commit(inner, 3);
        assertEquals(2, ((ItemLocation.Held) items.require(notebook.id()).location()).slot());
    }

    @Test
    void unexpectedCompanionPublicationFailureLatchesTheStore() {
        var fixture = ItemFixture.create();
        var items = fixture.items();
        var notebook = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var transaction = items.beginTransaction();
        var consumed = new ItemLocation.Consumed();
        transaction.move(notebook.id(), consumed);
        var alreadyOpen = items.beginTransaction();
        var failure = new IllegalStateException("unexpected apply failure");

        var fault = assertThrows(ItemCommitFailureException.class, () -> items.commit(transaction, 2,
            companion(() -> {}, () -> { throw failure; })));
        assertSame(failure, fault.getCause());
        assertEquals(consumed, items.snapshot().get(notebook.id()).location());
        assertSame(failure, assertThrows(ItemCommitFailureException.class, items::beginTransaction).getCause());
        assertThrows(ItemCommitFailureException.class, () -> alreadyOpen.require(UUID.randomUUID()));
        assertThrows(ItemCommitFailureException.class, () -> items.commit(alreadyOpen, 3));
        assertThrows(ItemCommitFailureException.class,
            () -> items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 4));
    }

    private static PreparedItemCompanion companion(Runnable validate, Runnable apply) {
        return new PreparedItemCompanion() {
            @Override public void validateCurrent() { validate.run(); }
            @Override public void applyPrepared() { apply.run(); }
        };
    }

    @Test
    void repeatedMoveRequestReturnsTheCommittedResult() {
        var fixture = ItemFixture.create();
        var notebook = fixture.items().create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        ItemApplicationService operations = new ItemApplicationService(fixture.items());
        UUID requestId = UUID.randomUUID();
        var move = new ItemMutation.Move(notebook.id(), new ItemLocation.Held(fixture.actor(), 1));

        var first = operations.moveItems(fixture.actor(), requestId, java.util.List.of(move), 2);
        var repeated = operations.moveItems(fixture.actor(), requestId, java.util.List.of(move), 3);

        assertEquals(first, repeated);
        assertEquals(new ItemLocation.Held(fixture.actor(), 1), fixture.items().require(notebook.id()).location());
        assertEquals(1, fixture.items().require(notebook.id()).revision());
    }

    @Test
    void reusingMoveRequestIdForDifferentCommandIsRejected() {
        var fixture = ItemFixture.create();
        var notebook = fixture.items().create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        ItemApplicationService operations = new ItemApplicationService(fixture.items());
        UUID requestId = UUID.randomUUID();

        var first = operations.moveItems(fixture.actor(), requestId,
            java.util.List.of(new ItemMutation.Move(notebook.id(), new ItemLocation.Held(fixture.actor(), 1))), 2);
        var reused = operations.moveItems(fixture.actor(), requestId,
            java.util.List.of(new ItemMutation.Move(notebook.id(), new ItemLocation.Held(fixture.actor(), 2))), 3);

        assertEquals(net.methanium.veiled.game.items.item.model.ItemOperationResult.Status.SUCCEEDED, first.status());
        assertEquals(net.methanium.veiled.game.items.item.model.ItemOperationResult.ItemError.INVALID_TARGET, reused.error());
        assertEquals(new ItemLocation.Held(fixture.actor(), 1), fixture.items().require(notebook.id()).location());
    }

    @Test
    void containerDefinitionsConstrainSlotsAndCategories() {
        var containers = new net.methanium.veiled.game.items.item.definitions.ItemContainerService();

        assertEquals(true, containers.accepts(ItemKind.CAMERA, 0, ItemKind.LENS));
        assertEquals(false, containers.accepts(ItemKind.CAMERA, 0, ItemKind.FILM_COLOR));
        assertEquals(true, containers.accepts(ItemKind.DOCUMENT_FOLDER, 29, ItemKind.PHOTOGRAPH));
        assertEquals(false, containers.accepts(ItemKind.DOCUMENT_FOLDER, 30, ItemKind.TORN_PAGE));
        assertEquals(true, containers.accepts(ItemKind.CAMERA_CASE, 0, ItemKind.CAMERA));
        assertEquals(true, containers.accepts(ItemKind.CAMERA_CASE, 3, ItemKind.CAMERA));
        assertEquals(false, containers.accepts(ItemKind.CAMERA_CASE, 0, ItemKind.FILM_COLOR));
        assertEquals(false, containers.accepts(ItemKind.CAMERA_CASE, 4, ItemKind.CAMERA));
        var caseDefinition = net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry.standard()
            .require("veiled:camera_case");
        assertEquals(4, caseDefinition.popup().cells().size());

        var fixture = ItemFixture.create();
        var cameraCase = fixture.items().create(ItemKind.CAMERA_CASE, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var camera = fixture.items().create(ItemKind.CAMERA, new ItemLocation.Held(fixture.actor(), 1), 0, 1);
        fixture.items().transfer(fixture.actor(), camera.id(), new ItemLocation.Contained(cameraCase.id(), 0), 1);
        assertEquals(new ItemLocation.Contained(cameraCase.id(), 0), fixture.items().require(camera.id()).location());
    }

    @Test
    void staleRevisionRejectsTheWholeBatch() {
        var fixture = ItemFixture.create();
        var notebook = fixture.items().create(ItemKind.NOTEBOOK, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        fixture.items().transfer(fixture.actor(), notebook.id(), new ItemLocation.Held(fixture.actor(), 1), 2);
        var before = fixture.items().require(notebook.id());

        assertThrows(net.methanium.veiled.game.items.item.model.StaleItemRevisionException.class,
            () -> fixture.items().apply(java.util.List.of(new ItemMutation.Move(notebook.id(),
                new ItemLocation.Held(fixture.actor(), 2), 0)), 3));
        assertEquals(before, fixture.items().require(notebook.id()));
    }

    @Test
    void containerSlotSwapIsAtomicAndRejectsStaleOrIncompatibleClicks() {
        var fixture = ItemFixture.create();
        var folder = fixture.items().create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var page = fixture.items().create(ItemKind.TORN_PAGE, new ItemLocation.Held(fixture.actor(), 1), 0, 1);
        var letter = fixture.items().create(ItemKind.LETTER, new ItemLocation.Contained(folder.id(), 0), 0, 1);
        ItemApplicationService operations = new ItemApplicationService(fixture.items());

        var result = operations.clickContainerSlot(fixture.actor(), UUID.randomUUID(), folder.id(), 0, 1, page.id(),
            folder.revision(), page.revision(), 2);

        assertEquals(net.methanium.veiled.game.items.item.model.ItemOperationResult.Status.SUCCEEDED, result.status());
        assertEquals(new ItemLocation.Contained(folder.id(), 0), fixture.items().require(page.id()).location());
        assertEquals(new ItemLocation.Held(fixture.actor(), 1), fixture.items().require(letter.id()).location());
        var stale = operations.clickContainerSlot(fixture.actor(), UUID.randomUUID(), folder.id(), 0, 1, null,
            folder.revision() + 1, -1, 3);
        assertEquals(net.methanium.veiled.game.items.item.model.ItemKind.LETTER, fixture.items().require(letter.id()).kind());
        assertEquals(net.methanium.veiled.game.items.item.model.ItemOperationResult.ItemError.STALE_REVISION, stale.error());
    }

    @Test
    void folderPagesCoverAllThirtySlotsWithoutOverlap() {
        var fixture = ItemFixture.create();
        var folder = fixture.items().create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var containers = fixture.items().containers();

        var first = containers.page(fixture.items(), folder.id(), 0, 6);
        var last = containers.page(fixture.items(), folder.id(), 4, 6);

        assertEquals(5, first.pageCount());
        assertEquals(6, first.slots().size());
        assertEquals(0, first.slots().getFirst().slot());
        assertEquals(29, last.slots().getLast().slot());
        assertThrows(IllegalArgumentException.class, () -> containers.page(fixture.items(), folder.id(), 5, 6));
    }

    @Test
    void cursorTransferPreservesIdentityAndNestedCustodyUntilSettled() {
        var fixture = ItemFixture.create();
        var folder = fixture.items().create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var letter = fixture.items().create(ItemKind.LETTER, new ItemLocation.Contained(folder.id(), 7), 0, 1);
        UUID identity = letter.id();

        fixture.items().transfer(fixture.actor(), letter.id(), new ItemLocation.Cursor(fixture.actor(), 42), 2);
        assertEquals(identity, fixture.items().require(identity).id());
        org.junit.jupiter.api.Assertions.assertTrue(fixture.items().itemsHeldBy(fixture.actor()).contains(identity));
        assertEquals(new ItemLocation.Cursor(fixture.actor(), 42), fixture.items().require(identity).location());

        fixture.items().transfer(fixture.actor(), identity, new ItemLocation.Contained(folder.id(), 7), 3);

        assertEquals(identity, fixture.items().containers().itemAt(fixture.items(), folder.id(), 7));
        assertEquals(0, fixture.custody().history(identity).size());
    }

    @Test
    void basicContainerClickRetriesUseStableRequestFingerprint() {
        var fixture = ItemFixture.create();
        var folder = fixture.items().create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(fixture.actor(), 0), 0, 1);
        var page = fixture.items().create(ItemKind.TORN_PAGE, new ItemLocation.Held(fixture.actor(), 1), 0, 1);
        ItemApplicationService operations = new ItemApplicationService(fixture.items());
        UUID requestId = UUID.randomUUID();

        var first = operations.clickContainerSlot(fixture.actor(), requestId, folder.id(), 0, 1, page.id(),
            folder.revision(), page.revision(), 2);
        var retry = operations.clickContainerSlot(fixture.actor(), requestId, folder.id(), 0, 1, page.id(),
            folder.revision(), page.revision(), 3);

        assertEquals(first, retry);
        assertEquals(new ItemLocation.Contained(folder.id(), 0), fixture.items().require(page.id()).location());
    }
}
