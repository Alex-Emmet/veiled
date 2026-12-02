package net.methanium.veiled.game.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.methanium.veiled.game.items.document.ContractService;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.document.DocumentStore;
import net.methanium.veiled.game.items.document.MailService;
import net.methanium.veiled.game.items.document.SealService;
import net.methanium.veiled.game.items.item.FingerprintService;
import net.methanium.veiled.game.items.item.ItemApplicationService;
import net.methanium.veiled.game.items.item.ItemPopupCommand;
import net.methanium.veiled.game.items.item.ItemPopupCommand.TargetAuthorization;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemOperationResult;
import net.methanium.veiled.game.items.item.model.ItemOperationResult.ItemError;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.session.state.MatchPhase;
import org.junit.jupiter.api.Test;

class ItemActionPolicyTest {
    private static final Supplier<ItemPopupCommand.Context> NO_FRESH_CONTEXT = () -> {
        throw new AssertionError("A recorded outcome must not read current match state");
    };

    private record World(ItemFixture fixture, DocumentStore documents, MailService mail, ItemApplicationService operations,
            UUID recipient) {
        static World create() {
            var fixture = ItemFixture.create();
            var documents = new DocumentStore();
            var items = fixture.items();
            var mail = new MailService(documents, items);
            var operations = new ItemApplicationService(items, null, new SealService(documents, items),
                new ContractService(documents, items), mail,
                new FingerprintService(fixture.custody(), new GameRandom(RandomDomain.FORENSICS.seed(5))), null);
            return new World(fixture, documents, mail, operations, UUID.randomUUID());
        }

        UUID actor() { return fixture.actor(); }

        MatchItem held(ItemKind kind, int slot) {
            return fixture.items().create(kind, new ItemLocation.Held(actor(), slot), kind == ItemKind.FINGERPRINT_POWDER ? 1 : 0, 1);
        }

        MatchItem document(ItemKind kind, DocumentRecord.Kind documentKind, UUID author, UUID addressee, int slot) {
            var item = fixture.items().create(kind, new ItemLocation.Held(actor(), slot), 0, 1);
            UUID page = documents.createNotebook(UUID.randomUUID()).pageIds().getFirst();
            documents.detach(page, author);
            if (documentKind != null) documents.transform(page, documentKind, author, addressee);
            documents.attachPhysicalItem(item.id(), page);
            return item;
        }

        ItemOperationResult apply(ItemPopupCommand command, ItemPopupCommand.Context context) {
            return operations.applyPopup(actor(), ItemRequestIds.create(), command, () -> context);
        }

        ItemPopupCommand.Context context(MatchPhase phase, Set<UUID> living, UUID seal, TargetAuthorization target) {
            return new ItemPopupCommand.Context(phase, 2, 30, living, seal, target);
        }
    }

    @Test void eachOperationKeepsItsExistingPhaseRule() {
        for (MatchPhase phase : MatchPhase.values()) {
            var world = World.create();
            var paper = world.document(ItemKind.TORN_PAGE, null, world.actor(), null, 0);
            var seal = world.held(ItemKind.SEAL, 1);
            var sealed = world.apply(new ItemPopupCommand.SealDocument(paper.id(), DocumentRecord.Kind.LETTER, world.recipient()),
                world.context(phase, Set.of(world.recipient()), seal.id(), null));
            assertEquals(phase == MatchPhase.FREE_DAY ? null : ItemError.INVALID_PHASE, sealed.error(), "seal in " + phase);

            var letter = world.document(ItemKind.LETTER, DocumentRecord.Kind.LETTER, world.actor(), world.recipient(), 3);
            var sent = world.apply(new ItemPopupCommand.SendLetter(letter.id(), world.recipient()),
                world.context(phase, Set.of(world.recipient()), null, null));
            assertEquals(phase == MatchPhase.NIGHT_SELECTION ? null : ItemError.INVALID_PHASE, sent.error(), "letter in " + phase);

            var will = world.document(ItemKind.LAST_WILL, DocumentRecord.Kind.LAST_WILL, world.actor(), world.recipient(), 4);
            var registered = world.apply(new ItemPopupCommand.RegisterWill(will.id()), world.context(phase, Set.of(), null, null));
            assertEquals(phase == MatchPhase.FREE_DAY ? null : ItemError.INVALID_PHASE, registered.error(), "will in " + phase);

            UUID author = UUID.randomUUID();
            var contract = world.document(ItemKind.CONTRACT, DocumentRecord.Kind.CONTRACT, author, world.actor(), 5);
            var contractSeal = world.fixture().items().create(ItemKind.SEAL, new ItemLocation.Held(world.actor(), 2), 0, 1);
            var signed = world.apply(new ItemPopupCommand.SignContract(contract.id()),
                world.context(phase, Set.of(), contractSeal.id(), null));
            assertNull(signed.error(), "contract signing has no phase gate, " + phase);
        }
    }

    @Test void aDeadActorKeepsTheExistingAccessAndOnlyRecipientsMustLive() {
        var world = World.create();
        var paper = world.document(ItemKind.TORN_PAGE, null, world.actor(), null, 0);
        UUID dead = UUID.randomUUID();
        var seal = world.held(ItemKind.SEAL, 1);
        assertEquals(ItemError.INVALID_TARGET, world.apply(new ItemPopupCommand.SealDocument(paper.id(), DocumentRecord.Kind.LETTER, dead),
            world.context(MatchPhase.FREE_DAY, Set.of(world.recipient()), seal.id(), null)).error());
        assertEquals(ItemError.INVALID_TARGET, world.apply(new ItemPopupCommand.SealDocument(paper.id(), DocumentRecord.Kind.LETTER,
            world.actor()), world.context(MatchPhase.FREE_DAY, Set.of(world.actor()), seal.id(), null)).error());
        assertNull(world.apply(new ItemPopupCommand.SealDocument(paper.id(), DocumentRecord.Kind.LETTER, world.recipient()),
            world.context(MatchPhase.FREE_DAY, Set.of(world.recipient()), seal.id(), null)).error(),
            "The actor is absent from the living set, but no blanket actor-alive rule exists");

        var letter = world.document(ItemKind.LETTER, DocumentRecord.Kind.LETTER, world.actor(), dead, 3);
        assertEquals(ItemError.INVALID_TARGET, world.apply(new ItemPopupCommand.SendLetter(letter.id(), dead),
            world.context(MatchPhase.NIGHT_SELECTION, Set.of(world.recipient()), null, null)).error());

        var will = world.document(ItemKind.LAST_WILL, DocumentRecord.Kind.LAST_WILL, world.actor(), dead, 4);
        assertNull(world.apply(new ItemPopupCommand.RegisterWill(will.id()), world.context(MatchPhase.FREE_DAY, Set.of(), null, null)).error(),
            "A will uses its committed recipient without a fresh liveness rule");
    }

    @Test void aCommittedDocumentReplaysWithoutASecondMaterialLookup() {
        var world = World.create();
        var seal = world.held(ItemKind.SEAL, 1);
        var spare = world.held(ItemKind.SEAL, 2);
        var paper = world.document(ItemKind.TORN_PAGE, null, world.actor(), null, 0);
        UUID request = ItemRequestIds.create();
        var command = new ItemPopupCommand.SealDocument(paper.id(), DocumentRecord.Kind.LETTER, world.recipient());
        var first = world.operations().applyPopup(world.actor(), request, command,
            () -> world.context(MatchPhase.FREE_DAY, Set.of(world.recipient()), seal.id(), null));
        assertNull(first.error());
        assertEquals(new ItemLocation.Consumed(), world.fixture().items().require(seal.id()).location());

        var replay = world.operations().applyPopup(world.actor(), request, command, NO_FRESH_CONTEXT);
        assertEquals(first, replay, "The phase changed and the seal is gone, but the recorded outcome returns");
        assertEquals(spare, world.fixture().items().require(spare.id()), "A replay must not spend another seal");
        assertEquals(first, world.operations().recordedResult(world.actor(), request));

        var changed = world.operations().applyPopup(world.actor(), request,
            new ItemPopupCommand.SealDocument(paper.id(), DocumentRecord.Kind.CONTRACT, world.recipient()), NO_FRESH_CONTEXT);
        assertEquals(ItemError.INVALID_TARGET, changed.error(), "Changed intent under one request ID is conflicting reuse");
    }

    @Test void aSentLetterReplaysAfterLeavingTheInventory() {
        var world = World.create();
        var letter = world.document(ItemKind.LETTER, DocumentRecord.Kind.LETTER, world.actor(), world.recipient(), 3);
        UUID request = ItemRequestIds.create();
        var command = new ItemPopupCommand.SendLetter(letter.id(), world.recipient());
        var first = world.operations().applyPopup(world.actor(), request, command,
            () -> world.context(MatchPhase.NIGHT_SELECTION, Set.of(world.recipient()), null, null));
        assertNull(first.error());
        assertEquals(first, world.operations().applyPopup(world.actor(), request, command, NO_FRESH_CONTEXT));
    }

    @Test void inspectionRequiresAMatchingServerAuthorization() {
        var world = World.create();
        var items = world.fixture().items();
        var powder = world.held(ItemKind.FINGERPRINT_POWDER, 1);
        var ground = items.create(ItemKind.NOTEBOOK, new ItemLocation.Ground(UUID.randomUUID()), 0, 1);
        var held = world.held(ItemKind.NOTEBOOK, 3);
        var other = items.create(ItemKind.NOTEBOOK, new ItemLocation.Held(UUID.randomUUID(), 0), 0, 1);

        var remote = new TargetAuthorization(world.actor(), ground.matchId(), ground.id(), ground.revision(), ground.location(),
            TargetAuthorization.Route.INVENTORY);
        assertEquals(ItemError.INVALID_TARGET, world.apply(new ItemPopupCommand.Inspect(powder.id(), ground.id(), ground.revision()),
            world.context(MatchPhase.FREE_DAY, Set.of(), null, remote)).error(), "A ground item is not an inventory target");
        assertEquals(ItemError.INVALID_TARGET, world.apply(new ItemPopupCommand.Inspect(powder.id(), ground.id(), ground.revision()),
            world.context(MatchPhase.FREE_DAY, Set.of(), null, null)).error(), "Ground location alone grants nothing");
        var foreign = new TargetAuthorization(world.actor(), other.matchId(), other.id(), other.revision(), other.location(),
            TargetAuthorization.Route.INVENTORY);
        assertEquals(ItemError.INVALID_TARGET, world.apply(new ItemPopupCommand.Inspect(powder.id(), other.id(), other.revision()),
            world.context(MatchPhase.FREE_DAY, Set.of(), null, foreign)).error(), "Another player's held item is not accessible");
        var authorized = new TargetAuthorization(world.actor(), held.matchId(), held.id(), held.revision(), held.location(),
            TargetAuthorization.Route.INVENTORY);
        assertEquals(ItemError.STALE_REVISION, world.apply(new ItemPopupCommand.Inspect(powder.id(), held.id(), held.revision() + 1),
            world.context(MatchPhase.FREE_DAY, Set.of(), null, authorized)).error());
        assertEquals(powder, items.require(powder.id()), "Rejected inspections must not consume powder");

        UUID request = ItemRequestIds.create();
        var command = new ItemPopupCommand.Inspect(powder.id(), held.id(), held.revision());
        var inspected = world.operations().applyPopup(world.actor(), request, command,
            () -> world.context(MatchPhase.NIGHT_SELECTION, Set.of(), null, authorized));
        assertNull(inspected.error());
        assertEquals(new ItemLocation.Consumed(), items.require(powder.id()).location());
        assertEquals(inspected, world.operations().applyPopup(world.actor(), request, command, NO_FRESH_CONTEXT),
            "A completed inspection replays without the consumed powder");

        var groundPowder = world.held(ItemKind.FINGERPRINT_POWDER, 4);
        var local = new TargetAuthorization(world.actor(), ground.matchId(), ground.id(), ground.revision(), ground.location(),
            TargetAuthorization.Route.GROUND);
        assertNull(world.apply(new ItemPopupCommand.Inspect(groundPowder.id(), ground.id(), ground.revision()),
            world.context(MatchPhase.FREE_DAY, Set.of(), null, local)).error(), "A physically verified ground target still works");
    }
}
