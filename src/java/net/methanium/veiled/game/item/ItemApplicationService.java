package net.methanium.veiled.game.item;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.document.ContractService;
import net.methanium.veiled.game.document.MailService;
import net.methanium.veiled.game.document.NotebookService;
import net.methanium.veiled.game.document.DocumentRecord;
import net.methanium.veiled.game.document.SealService;
import net.methanium.veiled.game.photography.PhotographyService;
import net.methanium.veiled.game.photography.PendingExposure;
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
    private final Map<RequestKey, ItemOperationResult> completed = new HashMap<>();
    private final Map<RequestKey, String> requestFingerprints = new HashMap<>();
    private final Map<RequestKey, DocumentRecord> completedDocumentEdits = new HashMap<>();
    private final Map<RequestKey, String> documentEditFingerprints = new HashMap<>();
    private final Map<RequestKey, PendingExposure> requestedExposures = new HashMap<>();
    private final Map<RequestKey, String> exposureFingerprints = new HashMap<>();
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
        ItemOperationResult cached = cached(actor, requestId, fingerprint("move", command));
        if (cached != null) return cached;
        if (closed) return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        Objects.requireNonNull(actor);
        Objects.requireNonNull(requestId);
        ItemOperationResult result;
        try {
            for (ItemMutation.Move move : command) {
                if (!items.controls(actor, move.itemId())) {
                    result = ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER);
                    return cache(actor, requestId, result);
                }
                if (move.destination() instanceof ItemLocation.Held held && !held.playerId().equals(actor)) {
                    result = ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET);
                    return cache(actor, requestId, result);
                }
                if (move.destination() instanceof ItemLocation.Contained contained
                        && !items.controls(actor, contained.parentItemId())) {
                    result = ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER);
                    return cache(actor, requestId, result);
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
        return cache(actor, requestId, result);
    }

    public ItemOperationResult clickContainerSlot(UUID actor, UUID requestId, UUID containerId, int containerSlot,
            int inventorySlot, UUID carriedItemId, long expectedContainerItemRevision,
            long expectedCarriedItemRevision, long tick) {
        String commandFingerprint = fingerprint("container-click-basic", containerId, containerSlot,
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
            expectedOccupantRevision, tick, fingerprint("container-click", containerId,
            containerSlot, inventorySlot, carriedItemId, expectedContainerItemRevision,
            expectedCarriedItemRevision, expectedOccupantId, expectedOccupantRevision));
    }

    private ItemOperationResult clickContainerSlot(UUID actor, UUID requestId, UUID containerId, int containerSlot,
            int inventorySlot, UUID carriedItemId, long expectedContainerItemRevision,
            long expectedCarriedItemRevision, UUID expectedOccupantId, long expectedOccupantRevision,
            long tick, String commandFingerprint) {
        ItemOperationResult cached = cached(actor, requestId, commandFingerprint);
        if (cached != null) return cached;
        if (closed) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            MatchItem container = items.require(containerId);
            if (!items.controls(actor, containerId) || container.revision() != expectedContainerItemRevision) {
                return cache(actor, requestId, ItemOperationResult.rejected(
                    container.revision() != expectedContainerItemRevision ? ItemOperationResult.ItemError.STALE_REVISION
                        : ItemOperationResult.ItemError.NOT_OWNER));
            }
            if (inventorySlot < 0) return cache(actor, requestId,
                ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
            UUID occupantId = items.containers().itemAt(items, containerId, containerSlot);
            MatchItem currentOccupant = occupantId == null ? null : items.require(occupantId);
            if (!Objects.equals(occupantId, expectedOccupantId)
                    || currentOccupant != null && currentOccupant.revision() != expectedOccupantRevision) {
                return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
            }
            List<ItemMutation.Move> moves = new java.util.ArrayList<>(2);
            if (carriedItemId == null) {
                if (occupantId == null) return cache(actor, requestId,
                    ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
                MatchItem occupant = items.require(occupantId);
                if (items.occupant(new ItemLocation.Held(actor, inventorySlot)) != null) {
                    return cache(actor, requestId,
                        ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
                }
                moves.add(new ItemMutation.Move(occupantId, new ItemLocation.Held(actor, inventorySlot), occupant.revision()));
            } else {
                MatchItem carried = items.require(carriedItemId);
                if (!(carried.location() instanceof ItemLocation.Held held) || !held.playerId().equals(actor)
                        || held.slot() != inventorySlot) {
                    return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
                }
                if (carried.revision() != expectedCarriedItemRevision) return cache(actor, requestId,
                    ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
                if (!items.containers().accepts(container.kind(), containerSlot, carried.kind())) {
                    return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INCOMPATIBLE_SLOT));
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
            return cache(actor, requestId, ItemOperationResult.success(moves.stream()
                .map(ItemMutation.Move::itemId).toList()));
        } catch (StaleItemRevisionException stale) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
        } catch (IllegalStateException occupied) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public ItemOperationResult installAttachment(UUID actor, UUID requestId, UUID cameraId, UUID attachmentId,
            int slot, long tick) {
        ItemOperationResult cached = cached(actor, requestId, fingerprint("install-attachment", cameraId,
            attachmentId, slot));
        if (cached != null) return cached;
        if (closed || photography == null) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            MatchItem camera = items.require(cameraId);
            MatchItem attachment = items.require(attachmentId);
            if (camera.kind() != ItemKind.CAMERA || !items.controls(actor, cameraId)
                    || !items.controls(actor, attachmentId)) {
                return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
            }
            if (!items.containers().accepts(ItemKind.CAMERA, slot, attachment.kind())) {
                return cache(actor, requestId,
                    ItemOperationResult.rejected(ItemOperationResult.ItemError.INCOMPATIBLE_SLOT));
            }
            if (!photography.hasCamera(cameraId)) {
                return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
            }
            photography.validateAttachment(cameraId, slot, attachmentId);
            ItemLocation destination = new ItemLocation.Contained(cameraId, slot);
            UUID occupant = items.containers().itemAt(items, cameraId, slot);
            if (occupant != null && !occupant.equals(attachmentId)) {
                return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
            }
            if (!destination.equals(attachment.location())) {
                items.apply(List.of(new ItemMutation.Move(attachmentId, destination, attachment.revision())), tick);
            }
            photography.installAttachment(cameraId, slot, attachmentId);
            return cache(actor, requestId, ItemOperationResult.success(List.of(cameraId, attachmentId)));
        } catch (StaleItemRevisionException stale) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
        } catch (IllegalStateException occupied) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INCOMPATIBLE_SLOT));
        }
    }

    public ItemOperationResult sealDocument(UUID actor, UUID requestId, UUID paperId, UUID sealId,
            DocumentRecord.Kind kind, UUID recipient, long tick) {
        ItemOperationResult cached = cached(actor, requestId, fingerprint("seal-document", paperId, sealId, kind, recipient));
        if (cached != null) return cached;
        if (closed || seals == null) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            seals.seal(actor, paperId, sealId, kind, recipient, tick);
            return cache(actor, requestId, ItemOperationResult.success(List.of(paperId, sealId)));
        } catch (IllegalArgumentException missing) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public ItemOperationResult signContract(UUID actor, UUID requestId, UUID contractId, UUID sealId, long tick) {
        ItemOperationResult cached = cached(actor, requestId, fingerprint("sign-contract", contractId, sealId));
        if (cached != null) return cached;
        if (closed || contracts == null) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            var result = contracts.finalizeContract(actor, contractId, sealId, tick);
            return cache(actor, requestId,
                ItemOperationResult.success(List.of(result.originalItemId(), result.copyItemId(), sealId)));
        } catch (IllegalArgumentException missing) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public ItemOperationResult sendLetter(UUID actor, UUID requestId, UUID letterId, UUID recipient,
            MatchPhase phase, int day, long tick) {
        ItemOperationResult cached = cached(actor, requestId,
            fingerprint("send-letter", letterId, recipient, phase, day));
        if (cached != null) return cached;
        if (phase != MatchPhase.NIGHT_SELECTION) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_PHASE));
        if (closed || mail == null) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            mail.sendLetter(actor, letterId, recipient, day + 1, tick);
            return cache(actor, requestId, ItemOperationResult.success(List.of(letterId)));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
        }
    }

    public ItemOperationResult investigate(UUID actor, UUID requestId, UUID powderId, UUID targetId, long tick) {
        ItemOperationResult cached = cached(actor, requestId, fingerprint("investigate", powderId, targetId));
        if (cached != null) return cached;
        if (closed || fingerprints == null) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            MatchItem powder = items.require(powderId);
            MatchItem target = items.require(targetId);
            if (powder.kind() != ItemKind.FINGERPRINT_POWDER || !items.controls(actor, powderId)) {
                return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
            }
            if (!(target.location() instanceof ItemLocation.Ground) && !items.controls(actor, targetId)) {
                return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
            }
            if (powder.remainingUses() == 0) return cache(actor, requestId,
                ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
            List<UUID> holders = fingerprints.investigate(targetId, tick);
            if (powder.remainingUses() == 1) {
                items.apply(List.of(new ItemMutation.SetUses(powderId, 0),
                    new ItemMutation.Move(powderId, new ItemLocation.Consumed(), powder.revision())), tick);
            } else {
                items.apply(List.of(new ItemMutation.SetUses(powderId, powder.remainingUses() - 1)), tick);
            }
            return cache(actor, requestId, ItemOperationResult.success(holders));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
        }
    }

    public ItemOperationResult placeItem(UUID actor, UUID requestId, UUID itemId,
            ItemLocation.Placed destination, long tick) {
        return moveItems(actor, requestId, List.of(new ItemMutation.Move(itemId, destination)), tick);
    }

    public ItemOperationResult retrievePlacedItem(UUID actor, UUID requestId, UUID itemId, int destinationSlot,
            long expectedRevision, long tick) {
        ItemOperationResult cached = cached(actor, requestId, fingerprint("retrieve-placed", itemId, destinationSlot, expectedRevision));
        if (cached != null) return cached;
        try {
            MatchItem item = items.require(itemId);
            if (item.kind() != ItemKind.LANTERN || !(item.location() instanceof ItemLocation.Placed)) {
                return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
            }
            ItemLocation.Held destination = new ItemLocation.Held(actor, destinationSlot);
            if (items.occupant(destination) != null) return cache(actor, requestId,
                ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
            items.apply(List.of(new ItemMutation.Move(itemId, destination, expectedRevision)), tick);
            return cache(actor, requestId, ItemOperationResult.success(List.of(itemId)));
        } catch (StaleItemRevisionException stale) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
        } catch (IllegalStateException occupied) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.SLOT_OCCUPIED));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public ItemOperationResult useLimitedTool(UUID actor, UUID requestId, UUID itemId,
            long expectedRevision, long tick) {
        ItemOperationResult cached = cached(actor, requestId, fingerprint("use-limited-tool", itemId, expectedRevision));
        if (cached != null) return cached;
        try {
            MatchItem item = items.require(itemId);
            if (!items.controls(actor, itemId)
                    || item.kind() != ItemKind.CROWBAR && item.kind() != ItemKind.LOCKPICK) {
                return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
            }
            if (item.revision() != expectedRevision) return cache(actor, requestId,
                ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
            if (item.remainingUses() < 1) return cache(actor, requestId,
                ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
            if (item.remainingUses() == 1) {
                items.apply(List.of(new ItemMutation.SetUses(itemId, 0),
                    new ItemMutation.Move(itemId, new ItemLocation.Consumed(), item.revision())), tick);
            } else {
                items.apply(List.of(new ItemMutation.SetUses(itemId, item.remainingUses() - 1)), tick);
            }
            return cache(actor, requestId, ItemOperationResult.success(List.of(itemId)));
        } catch (StaleItemRevisionException stale) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.STALE_REVISION));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.MISSING_MATERIAL));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        }
    }

    public ItemOperationResult tearOutPage(UUID actor, UUID requestId, UUID notebookId, int page,
            int destinationSlot, long expectedDocumentRevision, long tick) {
        ItemOperationResult cached = cached(actor, requestId, fingerprint("tear-out-page", notebookId, page,
            destinationSlot, expectedDocumentRevision));
        if (cached != null) return cached;
        if (closed || notebooks == null) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            UUID tornPage = notebooks.tearOut(actor, notebookId, page, destinationSlot,
                expectedDocumentRevision, tick);
            return cache(actor, requestId, ItemOperationResult.success(List.of(tornPage)));
        } catch (IllegalStateException staleOrOccupied) {
            return cache(actor, requestId, ItemOperationResult.rejected(
                staleOrOccupied.getMessage() != null && staleOrOccupied.getMessage().contains("Stale")
                    ? ItemOperationResult.ItemError.STALE_REVISION : ItemOperationResult.ItemError.SLOT_OCCUPIED));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
        }
    }

    public ItemOperationResult registerWill(UUID actor, UUID requestId, UUID willItemId, UUID recipientId,
            MatchPhase phase, long tick) {
        ItemOperationResult cached = cached(actor, requestId, fingerprint("register-will", willItemId, recipientId, phase));
        if (cached != null) return cached;
        if (phase != MatchPhase.FREE_DAY) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_PHASE));
        if (closed || mail == null) return cache(actor, requestId,
            ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        try {
            mail.registerWill(actor, willItemId, recipientId, tick);
            return cache(actor, requestId, ItemOperationResult.success(List.of(willItemId)));
        } catch (IllegalArgumentException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET));
        } catch (IllegalStateException invalid) {
            return cache(actor, requestId, ItemOperationResult.rejected(ItemOperationResult.ItemError.NOT_OWNER));
        }
    }

    public DocumentRecord editNotebookPage(UUID actor, UUID requestId, UUID notebookId, int page,
            long expectedRevision, String text) {
        RequestKey key = new RequestKey(actor, requestId);
        String fingerprint = fingerprint("edit-notebook", notebookId, page, expectedRevision, text);
        if (!acceptFingerprint(documentEditFingerprints, key, fingerprint)) {
            throw new IllegalArgumentException("Request ID was reused with a different command");
        }
        DocumentRecord previous = completedDocumentEdits.get(key);
        if (previous != null) return previous;
        if (closed || notebooks == null) throw new IllegalStateException("Item commands are closed");
        DocumentRecord edited = notebooks.edit(actor, notebookId, page, expectedRevision, text);
        completedDocumentEdits.put(key, edited);
        return edited;
    }

    public PendingExposure beginExposure(UUID actor, UUID requestId, UUID cameraId, double focalLengthMm,
            boolean flash, MatchPhase phase, long tick) {
        RequestKey key = new RequestKey(actor, requestId);
        String fingerprint = fingerprint("begin-exposure", cameraId, Double.doubleToLongBits(focalLengthMm), flash, phase);
        if (!acceptFingerprint(exposureFingerprints, key, fingerprint)) {
            throw new IllegalArgumentException("Request ID was reused with a different command");
        }
        PendingExposure previous = requestedExposures.get(key);
        if (previous != null) return previous;
        if (closed || photography == null) throw new IllegalStateException("Photography is unavailable");
        PendingExposure exposure = photography.beginExposure(actor, cameraId, focalLengthMm, flash, phase, tick);
        requestedExposures.put(key, exposure);
        return exposure;
    }

    public UUID finishExposure(UUID actor, UUID exposureId, byte[] image, long tick) throws IOException {
        if (closed || photography == null) throw new IllegalStateException("Photography is unavailable");
        return photography.finishExposure(actor, exposureId, image, tick);
    }

    public net.methanium.veiled.game.photography.UploadPreparation prepareUpload(UUID actor, UUID exposureId, long tick) {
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
        PendingExposure exposure = requestedExposures.get(new RequestKey(actor, requestId));
        if (exposure != null && photography.exposure(exposure.exposureId()).status()
                == net.methanium.veiled.game.photography.ExposureStatus.RESERVED) {
            photography.cancelExposure(actor, exposure.exposureId());
        }
        return exposure;
    }

    public void recordCaptureMetadata(UUID exposureId, String dimension, double x, double y, double z,
            float yaw, float pitch, String phase, UUID targetEntityId) {
        if (photography != null) photography.recordCaptureMetadata(exposureId, dimension, x, y, z,
            yaw, pitch, phase, targetEntityId);
    }

    private ItemOperationResult cached(UUID actor, UUID requestId, String fingerprint) {
        if (actor == null || requestId == null) return ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET);
        RequestKey key = new RequestKey(actor, requestId);
        if (!acceptFingerprint(requestFingerprints, key, fingerprint)) {
            return ItemOperationResult.rejected(ItemOperationResult.ItemError.INVALID_TARGET);
        }
        return completed.get(key);
    }

    private static boolean acceptFingerprint(Map<RequestKey, String> fingerprints, RequestKey key, String fingerprint) {
        String previous = fingerprints.putIfAbsent(key, fingerprint);
        return previous == null || previous.equals(fingerprint);
    }

    private static String fingerprint(String operation, Object... arguments) {
        return operation + java.util.Arrays.deepToString(arguments);
    }

    private ItemOperationResult cache(UUID actor, UUID requestId, ItemOperationResult result) {
        completed.put(new RequestKey(actor, requestId), result);
        return result;
    }

    public void close() {
        closed = true;
        completed.clear();
        requestFingerprints.clear();
        completedDocumentEdits.clear();
        documentEditFingerprints.clear();
        requestedExposures.clear();
        exposureFingerprints.clear();
    }

    private record RequestKey(UUID actor, UUID requestId) {}
}
