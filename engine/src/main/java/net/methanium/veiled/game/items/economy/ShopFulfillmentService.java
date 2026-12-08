package net.methanium.veiled.game.items.economy;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.items.document.DocumentStore;
import net.methanium.veiled.game.items.item.model.ItemCreation;
import net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.items.photography.CameraState;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.game.items.photography.LensState;
import net.methanium.veiled.game.items.photography.PhotographyService;

public final class ShopFulfillmentService {
    public enum FulfillmentStatus { PREPARED, MATERIALIZED }

    public record FulfillmentRecord(UUID orderId, UUID buyer, List<UUID> createdItems, FulfillmentStatus status) {
        public FulfillmentRecord { createdItems = List.copyOf(createdItems); }
    }

    private final ItemService items;
    private final DocumentStore documents;
    private final PhotographyService photography;
    private final ItemDefinitionRegistry definitions;
    private final Map<UUID, FulfillmentRecord> byOrderId = new HashMap<>();
    private final Map<UUID, UUID> orderByPrimaryItem = new HashMap<>();

    public ShopFulfillmentService(ItemService items, DocumentStore documents, PhotographyService photography,
            ItemDefinitionRegistry definitions) {
        this.items = items;
        this.documents = documents;
        this.photography = photography;
        this.definitions = definitions;
    }

    public MatchItem prepare(ShopOrder order, long tick) {
        FulfillmentRecord record = byOrderId.get(order.id());
        if (record == null) {
            List<UUID> ids = order.item() == ItemKind.CAMERA
                ? List.of(UUID.randomUUID(), UUID.randomUUID()) : List.of(UUID.randomUUID());
            record = new FulfillmentRecord(order.id(), order.buyer(), ids, FulfillmentStatus.PREPARED);
            byOrderId.put(order.id(), record);
            orderByPrimaryItem.put(ids.getFirst(), order.id());
        } else if (!record.buyer().equals(order.buyer())) {
            throw new IllegalStateException("Order fulfillment buyer changed");
        }

        UUID primaryId = record.createdItems().getFirst();
        if (!items.contains(primaryId)) {
            ItemDefinitionRegistry.ItemDefinition definition = definitions.require(order.definitionId());
            ItemKind kind = definition.kind();
            int uses = definition.initialUses();
            ItemLocation location = new ItemLocation.Delivery(order.buyer());
            if (kind == ItemKind.CAMERA) {
                items.createBatch(List.of(
                    new ItemCreation(primaryId, definition.id(), kind, location, uses),
                    new ItemCreation(record.createdItems().get(1), "veiled:lens_standard", ItemKind.LENS,
                        new ItemLocation.Contained(primaryId, 0), 0)), tick);
            } else {
                items.create(primaryId, definition.id(), location, uses, tick);
            }
        }

        initializeProduct(order.item(), order.definitionId(), record.createdItems());
        return items.require(primaryId);
    }

    private final java.util.LinkedHashSet<UUID> materializationObligations = new java.util.LinkedHashSet<>();

    public void retainMaterialization(UUID itemId) {
        items.require(itemId);
        materializationObligations.add(itemId);
    }

    public UUID pollMaterialization() {
        var iterator = materializationObligations.iterator();
        if (!iterator.hasNext()) return null;
        UUID itemId = iterator.next();
        iterator.remove();
        materializationObligations.add(itemId);
        return itemId;
    }

    public void completeMaterialization(UUID itemId) {
        materializationObligations.remove(itemId);
        orderByPrimaryItem.remove(itemId);
    }

    public void clearMaterializations() { materializationObligations.clear(); }

    public void markMaterialized(UUID orderId) {
        FulfillmentRecord record = byOrderId.get(orderId);
        if (record == null) throw new IllegalArgumentException("Unknown fulfillment");
        byOrderId.put(orderId, new FulfillmentRecord(record.orderId(), record.buyer(), record.createdItems(),
            FulfillmentStatus.MATERIALIZED));
    }

    public void markItemMaterialized(UUID itemId) {
        UUID orderId = orderByPrimaryItem.get(itemId);
        if (orderId != null) markMaterialized(orderId);
    }

    public UUID orderIdForPrimaryItem(UUID itemId) { return orderByPrimaryItem.get(itemId); }

    public FulfillmentRecord fulfillment(UUID orderId) { return byOrderId.get(orderId); }

    private void initializeProduct(ItemKind kind, String definitionId, List<UUID> itemIds) {
        UUID itemId = itemIds.getFirst();
        switch (kind) {
            case NOTEBOOK -> { if (!documents.hasNotebook(itemId)) documents.createNotebook(itemId); }
            case CAMERA -> {
                photography.ensureCamera(new CameraState(itemId, 28));
                UUID lensId = itemIds.get(1);
                var lens = definitions.require("veiled:lens_standard");
                photography.registerLens(lensId, lens.minimumFocalLengthMm(), lens.maximumFocalLengthMm());
                photography.installLens(itemId, lensId,
                    new LensState(lens.minimumFocalLengthMm(), lens.maximumFocalLengthMm()));
            }
            case LENS -> {
                var lens = definitions.require(definitionId);
                photography.registerLens(itemId, lens.minimumFocalLengthMm(), lens.maximumFocalLengthMm());
            }
            case FILM_BW -> photography.ensureFilm(itemId, FilmState.Type.BLACK_AND_WHITE);
            case FILM_COLOR -> photography.ensureFilm(itemId, FilmState.Type.COLOR);
            default -> { }
        }
    }
}
