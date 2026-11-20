package net.methanium.veiled.game.items.item;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.items.document.ContractService;
import net.methanium.veiled.game.items.document.MailService;
import net.methanium.veiled.game.items.document.NotebookService;
import net.methanium.veiled.game.items.document.NotebookOperationOutcome;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.document.SealService;
import net.methanium.veiled.game.items.photography.PhotographyService;
import net.methanium.veiled.game.items.photography.PendingExposure;
import java.io.IOException;

/** Authenticates player item commands before passing a complete mutation set to the item service. */
public final class ItemApplicationService {
    private final ItemService items;
    private final PhotographyService photography;
    private final SealService seals;
    private final ContractService contracts;
    private final MailService mail;
    private final NotebookService notebooks;
    private final FingerprintService fingerprints;
    private sealed interface OrdinaryOutcome {
        record Item(ItemOperationResult result) implements OrdinaryOutcome {}
        record Notebook(NotebookOperationOutcome result) implements OrdinaryOutcome {}
    }
    private record SaveRequest(UUID notebook, int page, long revision, String fingerprint) {}
    private record ExposureRequest(UUID camera, long focalLengthBits, boolean flash, MatchPhase phase) {}
    private final RequestReplayLog<ItemRequest, OrdinaryOutcome> requests = new RequestReplayLog<>();
    private final RequestReplayLog<SaveRequest, NotebookOperationOutcome> saves = new RequestReplayLog<>(32, 1024);
    private final RequestReplayLog<ExposureRequest, PendingExposure> exposures = new RequestReplayLog<>();
    private boolean closed;

    public ItemApplicationService(ItemService items) {
        this(items, null, null, null, null, null, null);
    }

    public ItemApplicationService(ItemService items, PhotographyService photography, SealService seals,
            ContractService contracts, MailService mail, FingerprintService fingerprints, NotebookService notebooks) {
        this.items = Objects.requireNonNull(items);
        this.photography = photography;
        this.seals = seals;
        this.contracts = contracts;
        this.mail = mail;
        this.fingerprints = fingerprints;
        this.notebooks = notebooks;
    }

    public ItemOperationResult moveItems(UUID actor, UUID requestId, List<ItemMutation.Move> moves, long tick) {
        List<ItemMutation.Move> command = List.copyOf(moves);
        ItemRequest request = new ItemRequest.Move(command);
        ItemOperationResult cached = cached(actor, requestId, request);
        if (cached != null) return cached;
        if (closed) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        Objects.requireNonNull(actor);
        Objects.requireNonNull(requestId);
        ItemOperationResult result;
        try {
            for (ItemMutation.Move move : command) {
                if (items.usageScope(move.itemId()) != ItemUsageScope.MATCH_ITEM)
                    return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INCOMPATIBLE_SLOT));
                if (!items.controls(actor, move.itemId())) {
                    result = ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER);
                    return cache(actor, requestId, request, result);
                }
                if (move.destination() instanceof ItemLocation.Held held && !held.playerId().equals(actor)) {
                    result = ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET);
                    return cache(actor, requestId, request, result);
                }
                if (move.destination() instanceof ItemLocation.Contained contained
                        && !items.controls(actor, contained.parentItemId())) {
                    result = ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER);
                    return cache(actor, requestId, request, result);
                }
            }
            items.apply(command, tick);
            result = ItemOperationResult.success(command.stream().map(ItemMutation.Move::itemId).toList());
        } catch (IllegalStateException occupiedOrInvalid) {
            result = ItemOperationResult.rejected(occupiedOrInvalid instanceof StaleItemRevisionException
                ? ItemOperationResult.ItemError.STALE_REVISION : ItemOperationResult.ItemError.SLOT_OCCUPIED);
        } catch (IllegalArgumentException invalid) {
            result = ItemOperationResult.rejected(ItemOperationResult.ItemError.INCOMPATIBLE_SLOT);
        }
        return cache(actor, requestId, request, result);
    }

    public ItemOperationResult clickContainerSlot(UUID actor, UUID requestId, UUID containerId, int containerSlot,
            int inventorySlot, UUID carriedItemId, long expectedContainerItemRevision,
            long expectedCarriedItemRevision, long tick) {
        ItemRequest commandFingerprint = new ItemRequest.ContainerBasic(containerId, containerSlot,
            inventorySlot, carriedItemId, expectedContainerItemRevision, expectedCarriedItemRevision);
        ItemOperationResult cached = cached(actor, requestId, commandFingerprint);
        if (cached != null) return cached;
        UUID occupantId = items.containers().itemAt(items, containerId, containerSlot);
        MatchItem occupant = occupantId == null ? null : items.require(occupantId);
        return clickContainerSlot(actor, requestId, containerId, containerSlot, inventorySlot, carriedItemId,
            expectedContainerItemRevision, expectedCarriedItemRevision, occupantId,
            occupant == null ? -1 : occupant.revision(), tick, commandFingerprint);
    }

    public ItemOperationResult clickContainerSlot(UUID actor, UUID requestId, UUID containerId, int containerSlot,
            int inventorySlot, UUID carriedItemId, long expectedContainerItemRevision,
            long expectedCarriedItemRevision, UUID expectedOccupantId, long expectedOccupantRevision, long tick) {
        return clickContainerSlot(actor, requestId, containerId, containerSlot, inventorySlot, carriedItemId,
            expectedContainerItemRevision, expectedCarriedItemRevision, expectedOccupantId,
            expectedOccupantRevision, tick, new ItemRequest.Container(containerId,
            containerSlot, inventorySlot, carriedItemId, expectedContainerItemRevision,
            expectedCarriedItemRevision, expectedOccupantId, expectedOccupantRevision));
    }

    private ItemOperationResult clickContainerSlot(UUID actor, UUID requestId, UUID containerId, int containerSlot,
            int inventorySlot, UUID carriedItemId, long expectedContainerItemRevision,
            long expectedCarriedItemRevision, UUID expectedOccupantId, long expectedOccupantRevision,
            long tick, ItemRequest commandFingerprint) {
        ItemRequest request = commandFingerprint;
        ItemOperationResult cached = cached(actor, requestId, commandFingerprint);
        if (cached != null) return cached;
        if (closed) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            MatchItem container = items.require(containerId);
            if (!items.controls(actor, containerId) || container.revision() != expectedContainerItemRevision) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(
                    container.revision() != expectedContainerItemRevision ? ItemOperationResult.ItemError.STALE_REVISION
                        : ItemOperationResult.ItemError.NOT_OWNER));
            }
            if (inventorySlot < 0) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
            UUID occupantId = items.containers().itemAt(items, containerId, containerSlot);
            MatchItem currentOccupant = occupantId == null ? null : items.require(occupantId);
            if (!Objects.equals(occupantId, expectedOccupantId)
                    || currentOccupant != null && currentOccupant.revision() != expectedOccupantRevision) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
            }
            List<ItemMutation.Move> moves = new java.util.ArrayList<>(2);
            if (carriedItemId == null) {
                if (occupantId == null) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
                MatchItem occupant = items.require(occupantId);
                if (items.occupant(new ItemLocation.Held(actor, inventorySlot)) != null) {
                    return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
                }
                moves.add(new ItemMutation.Move(occupantId, new ItemLocation.Held(actor, inventorySlot), occupant.revision()));
            } else {
                MatchItem carried = items.require(carriedItemId);
                if (!(carried.location() instanceof ItemLocation.Held held) || !held.playerId().equals(actor)
                        || held.slot() != inventorySlot) {
                    return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
                }
                if (carried.revision() != expectedCarriedItemRevision) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
                if (!items.containers().accepts(container.kind(), containerSlot, carried.kind())) {
                    return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INCOMPATIBLE_SLOT));
                }
                moves.add(new ItemMutation.Move(carried.id(), new ItemLocation.Contained(containerId, containerSlot),
                    carried.revision()));
                if (occupantId != null) {
                    MatchItem occupant = items.require(occupantId);
                    moves.add(new ItemMutation.Move(occupantId, new ItemLocation.Held(actor, inventorySlot),
                        occupant.revision()));
                }
            }
            items.apply(moves, tick);
            return cache(actor, requestId, request, ItemOperationResult.success(moves.stream()
                .map(ItemMutation.Move::itemId).toList()));
        } catch (StaleItemRevisionException stale) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
        } catch (IllegalStateException occupied) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public ItemOperationResult installAttachment(UUID actor, UUID requestId, UUID cameraId, UUID attachmentId,
            int slot, long tick) {
        ItemRequest request = new ItemRequest.Install(cameraId, attachmentId, slot);
        ItemOperationResult cached = cached(actor, requestId, request);
        if (cached != null) return cached;
        if (closed || photography == null) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            MatchItem camera = items.require(cameraId);
            MatchItem attachment = items.require(attachmentId);
            if (camera.kind() != ItemKind.CAMERA || !items.controls(actor, cameraId)
                    || !items.controls(actor, attachmentId)) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
            }
            if (!items.containers().accepts(ItemKind.CAMERA, slot, attachment.kind())) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INCOMPATIBLE_SLOT));
            }
            if (!photography.hasCamera(cameraId)) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
            }
            photography.validateAttachment(cameraId, slot, attachmentId);
            ItemLocation destination = new ItemLocation.Contained(cameraId, slot);
            UUID occupant = items.containers().itemAt(items, cameraId, slot);
            if (occupant != null && !occupant.equals(attachmentId)) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
            }
            if (!destination.equals(attachment.location())) {
                items.apply(List.of(new ItemMutation.Move(attachmentId, destination, attachment.revision())), tick);
            }
            photography.installAttachment(cameraId, slot, attachmentId);
            return cache(actor, requestId, request, ItemOperationResult.success(List.of(cameraId, attachmentId)));
        } catch (StaleItemRevisionException stale) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
        } catch (IllegalStateException occupied) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INCOMPATIBLE_SLOT));
        }
    }

    public ItemOperationResult sealDocument(UUID actor, UUID requestId, UUID paperId, UUID sealId,
            DocumentRecord.Kind kind, UUID recipient, long tick) {
        ItemRequest request = new ItemRequest.Seal(paperId, sealId, kind, recipient);
        ItemOperationResult cached = cached(actor, requestId, request);
        if (cached != null) return cached;
        if (closed || seals == null) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            seals.seal(actor, paperId, sealId, kind, recipient, tick);
            return cache(actor, requestId, request, ItemOperationResult.success(List.of(paperId, sealId)));
        } catch (IllegalArgumentException missing) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public ItemOperationResult signContract(UUID actor, UUID requestId, UUID contractId, UUID sealId, long tick) {
        ItemRequest request = new ItemRequest.Sign(contractId, sealId);
        ItemOperationResult cached = cached(actor, requestId, request);
        if (cached != null) return cached;
        if (closed || contracts == null) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            var result = contracts.finalizeContract(actor, contractId, sealId, tick);
            return cache(actor, requestId, request, ItemOperationResult.success(List.of(result.originalItemId(), result.copyItemId(), sealId)));
        } catch (IllegalArgumentException missing) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public ItemOperationResult sendLetter(UUID actor, UUID requestId, UUID letterId, UUID recipient,
            MatchPhase phase, int day, long tick) {
        ItemRequest request = new ItemRequest.SendLetter(letterId, recipient, phase, day);
        ItemOperationResult cached = cached(actor, requestId, request);
        if (cached != null) return cached;
        if (phase != MatchPhase.NIGHT_SELECTION) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_PHASE));
        if (closed || mail == null) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            mail.sendLetter(actor, letterId, recipient, day + 1, tick);
            return cache(actor, requestId, request, ItemOperationResult.success(List.of(letterId)));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
        }
    }

    public ItemOperationResult investigate(UUID actor, UUID requestId, UUID powderId, UUID targetId, long tick) {
        ItemRequest request = new ItemRequest.Investigate(powderId, targetId);
        ItemOperationResult cached = cached(actor, requestId, request);
        if (cached != null) return cached;
        if (closed || fingerprints == null) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            MatchItem powder = items.require(powderId);
            MatchItem target = items.require(targetId);
            if (powder.kind() != ItemKind.FINGERPRINT_POWDER || !items.controls(actor, powderId)) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
            }
            if (!(target.location() instanceof ItemLocation.Ground) && !items.controls(actor, targetId)) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
            }
            if (powder.remainingUses() == 0) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
            List<UUID> holders = fingerprints.investigate(targetId, tick);
            if (powder.remainingUses() == 1) {
                items.apply(List.of(new ItemMutation.SetUses(powderId, 0),
                    new ItemMutation.Move(powderId, new ItemLocation.Consumed(), powder.revision())), tick);
            } else {
                items.apply(List.of(new ItemMutation.SetUses(powderId, powder.remainingUses() - 1)), tick);
            }
            return cache(actor, requestId, request, ItemOperationResult.success(holders));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
        }
    }

    public ItemOperationResult placeItem(UUID actor, UUID requestId, UUID itemId,
            ItemLocation.Placed destination, long tick) {
        return moveItems(actor, requestId, List.of(new ItemMutation.Move(itemId, destination)), tick);
    }

    public ItemOperationResult retrievePlacedItem(UUID actor, UUID requestId, UUID itemId, int destinationSlot,
            long expectedRevision, long tick) {
        ItemRequest request = new ItemRequest.Retrieve(itemId, destinationSlot, expectedRevision);
        ItemOperationResult cached = cached(actor, requestId, request);
        if (cached != null) return cached;
        try {
            MatchItem item = items.require(itemId);
            if (item.kind() != ItemKind.LANTERN || !(item.location() instanceof ItemLocation.Placed)) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
            }
            ItemLocation.Held destination = new ItemLocation.Held(actor, destinationSlot);
            if (items.occupant(destination) != null) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
            items.apply(List.of(new ItemMutation.Move(itemId, destination, expectedRevision)), tick);
            return cache(actor, requestId, request, ItemOperationResult.success(List.of(itemId)));
        } catch (StaleItemRevisionException stale) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
        } catch (IllegalStateException occupied) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public ItemOperationResult useLimitedTool(UUID actor, UUID requestId, UUID itemId,
            long expectedRevision, long tick) {
        ItemRequest request = new ItemRequest.UseTool(itemId, expectedRevision);
        ItemOperationResult cached = cached(actor, requestId, request);
        if (cached != null) return cached;
        try {
            MatchItem item = items.require(itemId);
            if (!items.controls(actor, itemId)
                    || item.kind() != ItemKind.CROWBAR && item.kind() != ItemKind.LOCKPICK) {
                return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
            }
            if (item.revision() != expectedRevision) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
            if (item.remainingUses() < 1) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
            if (item.remainingUses() == 1) {
                items.apply(List.of(new ItemMutation.SetUses(itemId, 0),
                    new ItemMutation.Move(itemId, new ItemLocation.Consumed(), item.revision())), tick);
            } else {
                items.apply(List.of(new ItemMutation.SetUses(itemId, item.remainingUses() - 1)), tick);
            }
            return cache(actor, requestId, request, ItemOperationResult.success(List.of(itemId)));
        } catch (StaleItemRevisionException stale) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public NotebookOperationOutcome tearOutPage(UUID actor, UUID requestId, UUID notebookId, int page,
            int destinationSlot, long expectedDocumentRevision, long tick) {
        return tearOutPage(actor, requestId, notebookId, page, destinationSlot, expectedDocumentRevision, tick, true);
    }

    public NotebookOperationOutcome tearOutPage(UUID actor, UUID requestId, UUID notebookId, int page,
            int destinationSlot, long expectedDocumentRevision, long tick, boolean destinationAvailable) {
        var invalid = new NotebookOperationOutcome.Rejected(ItemOperationResult.ItemError.INVALID_TARGET);
        if (actor == null || requestId == null) return invalid;
        var key = new RequestReplayLog.Key(actor, requestId);
        var request = new ItemRequest.TearOut(notebookId, page, destinationSlot, expectedDocumentRevision);
        var admission = requests.admit(key, request);
        if (admission instanceof RequestReplayLog.Admission.Conflict<OrdinaryOutcome>
                || admission instanceof RequestReplayLog.Admission.Unavailable<OrdinaryOutcome>) return invalid;
        if (admission instanceof RequestReplayLog.Admission.Replay<OrdinaryOutcome> replay)
            return replay.result() instanceof OrdinaryOutcome.Notebook notebook ? notebook.result() : invalid;
        if (!destinationAvailable) return cacheNotebook(key, request, new NotebookOperationOutcome.Rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
        if (closed || notebooks == null) return cacheNotebook(key, request, invalid);
        try {
            return cacheNotebook(key, request, notebooks.tearOut(actor, notebookId, page, destinationSlot, expectedDocumentRevision, tick));
        } catch (net.methanium.veiled.game.items.document.StaleDocumentRevisionException stale) {
            return cacheNotebook(key, request, new NotebookOperationOutcome.Rejected(ItemOperationResult.ItemError.STALE_REVISION));
        } catch (IllegalStateException occupied) {
            return cacheNotebook(key, request, new NotebookOperationOutcome.Rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
        } catch (IllegalArgumentException failure) {
            return cacheNotebook(key, request, new NotebookOperationOutcome.Rejected(ItemOperationResult.ItemError.NOT_OWNER));
        }
    }

    public ItemOperationResult registerWill(UUID actor, UUID requestId, UUID willItemId, UUID recipientId,
            MatchPhase phase, long tick) {
        ItemRequest request = new ItemRequest.RegisterWill(willItemId, recipientId, phase);
        ItemOperationResult cached = cached(actor, requestId, request);
        if (cached != null) return cached;
        if (phase != MatchPhase.FREE_DAY) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_PHASE));
        if (closed || mail == null) return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            mail.registerWill(actor, willItemId, recipientId, tick);
            return cache(actor, requestId, request, ItemOperationResult.success(List.of(willItemId)));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, request, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
        }
    }

    public NotebookOperationOutcome editNotebookPage(UUID actor, UUID requestId, UUID notebookId, int page,
            long expectedRevision, String text) {
        var invalid = new NotebookOperationOutcome.Rejected(ItemOperationResult.ItemError.INVALID_TARGET);
        if (actor == null || requestId == null) return invalid;
        var key = new RequestReplayLog.Key(actor, requestId);
        if (text == null || text.length() > 4096) return invalid;
        var request = new SaveRequest(notebookId, page, expectedRevision, notebookFingerprint(text));
        var admission = saves.admit(key, request);
        if (admission instanceof RequestReplayLog.Admission.Conflict<NotebookOperationOutcome>
                || admission instanceof RequestReplayLog.Admission.Unavailable<NotebookOperationOutcome>) return invalid;
        if (admission instanceof RequestReplayLog.Admission.Replay<NotebookOperationOutcome> replay) return replay.result();
        NotebookOperationOutcome outcome;
        try {
            if (closed || notebooks == null) return saves.remember(key, request, invalid);
            DocumentRecord edited = notebooks.edit(actor, notebookId, page, expectedRevision, text);
            outcome = new NotebookOperationOutcome.Saved(edited.id(), edited.revision(), edited.text());
        } catch (net.methanium.veiled.game.items.document.StaleDocumentRevisionException stale) {
            outcome = new NotebookOperationOutcome.Rejected(ItemOperationResult.ItemError.STALE_REVISION);
        } catch (IllegalArgumentException invalidArgument) {
            outcome = new NotebookOperationOutcome.Rejected(ItemOperationResult.ItemError.INVALID_TARGET);
        } catch (IllegalStateException invalidState) {
            outcome = new NotebookOperationOutcome.Rejected(ItemOperationResult.ItemError.NOT_OWNER);
        }
        return saves.remember(key, request, outcome);
    }

    private static String notebookFingerprint(String text) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            for (int index = 0; index < text.length(); index++) {
                char character = text.charAt(index);
                digest.update((byte) (character >>> 8));
                digest.update((byte) character);
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    public PendingExposure beginExposure(UUID actor, UUID requestId, UUID cameraId, double focalLengthMm,
            boolean flash, MatchPhase phase, long tick) {
        var key = new RequestReplayLog.Key(actor, requestId);
        var request = new ExposureRequest(cameraId, Double.doubleToLongBits(focalLengthMm), flash, phase);
        var admission = exposures.admit(key, request);
        if (admission instanceof RequestReplayLog.Admission.Conflict<PendingExposure>)
            throw new IllegalArgumentException("Request ID was reused with a different command");
        if (admission instanceof RequestReplayLog.Admission.Unavailable<PendingExposure>)
            throw new IllegalStateException("Exposure request is expired or replay capacity is full");
        if (admission instanceof RequestReplayLog.Admission.Replay<PendingExposure> replay) return replay.result();
        if (closed || photography == null) throw new IllegalStateException("Photography is unavailable");
        return exposures.remember(key, request, photography.beginExposure(actor, cameraId, focalLengthMm, flash, phase, tick));
    }

    public UUID finishExposure(UUID actor, UUID exposureId, byte[] image, long tick) throws IOException {
        if (closed || photography == null) throw new IllegalStateException("Photography is unavailable");
        return photography.finishExposure(actor, exposureId, image, tick);
    }

    public net.methanium.veiled.game.items.photography.UploadPreparation prepareUpload(UUID actor, UUID exposureId, long tick) {
        if (closed || photography == null) throw new IllegalStateException("Photography is unavailable");
        return photography.prepareUpload(actor, exposureId, tick);
    }

    public UUID commitStoredExposure(UUID actor, UUID exposureId, long tick) {
        if (closed || photography == null) throw new IllegalStateException("Photography is unavailable");
        return photography.commitStoredExposure(actor, exposureId, tick);
    }

    public void cancelExposure(UUID actor, UUID exposureId) {
        if (photography != null) photography.cancelExposure(actor, exposureId);
    }

    public PendingExposure cancelExposureRequest(UUID actor, UUID requestId) {
        if (photography == null) return null;
        PendingExposure exposure = exposures.result(new RequestReplayLog.Key(actor, requestId));
        if (exposure != null && photography.exposure(exposure.exposureId()).status()
                == net.methanium.veiled.game.items.photography.ExposureStatus.RESERVED) {
            photography.cancelExposure(actor, exposure.exposureId());
        }
        return exposure;
    }

    public void recordCaptureMetadata(UUID exposureId, String dimension, double x, double y, double z,
            float yaw, float pitch, String phase, UUID targetEntityId) {
        if (photography != null) photography.recordCaptureMetadata(exposureId, dimension, x, y, z,
            yaw, pitch, phase, targetEntityId);
    }

    private ItemOperationResult cached(UUID actor, UUID requestId, ItemRequest command) {
        if (actor == null || requestId == null) return ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET);
        var admission = requests.admit(new RequestReplayLog.Key(actor, requestId), command);
        if (admission instanceof RequestReplayLog.Admission.Conflict<OrdinaryOutcome>
                || admission instanceof RequestReplayLog.Admission.Unavailable<OrdinaryOutcome>)
            return ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET);
        if (admission instanceof RequestReplayLog.Admission.Replay<OrdinaryOutcome> replay)
            return replay.result() instanceof OrdinaryOutcome.Item item ? item.result()
                : ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET);
        return null;
    }

    private ItemOperationResult cache(UUID actor, UUID requestId, ItemRequest request, ItemOperationResult result) {
        requests.remember(new RequestReplayLog.Key(actor, requestId), request, new OrdinaryOutcome.Item(result));
        return result;
    }

    private NotebookOperationOutcome cacheNotebook(RequestReplayLog.Key key, ItemRequest request, NotebookOperationOutcome result) {
        requests.remember(key, request, new OrdinaryOutcome.Notebook(result));
        return result;
    }

    public void close() {
        closed = true;
        requests.close();
        saves.close();
        exposures.close();
    }
}
