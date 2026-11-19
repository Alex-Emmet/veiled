package net.methanium.veiled.server.item.inventory;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.network.payload.inventory.PopupStatePayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import static net.methanium.veiled.server.item.inventory.VeiledInventoryMenu.POPUP_CAPACITY;

final class ItemPopupSessionController {
    private final VeiledInventoryMenu menu;
    private final Inventory inventory;
    private final GameSession session;
    private final UUID ownerId;
    private final ItemStackAdapter stackAdapter;
    private final SimpleContainer popupProjection;
    private final VeiledInventoryMenu.PopupSlot[] popupSlots;
    private PopupSession popup;
    private long popupGeneration;
    private net.methanium.veiled.network.payload.inventory.CameraAttachmentInfoPayload lastCameraInfo;

    ItemPopupSessionController(VeiledInventoryMenu menu, Inventory inventory, GameSession session, UUID ownerId,
            ItemStackAdapter stackAdapter, SimpleContainer popupProjection, VeiledInventoryMenu.PopupSlot[] popupSlots) {
        this.menu = menu;
        this.inventory = inventory;
        this.session = session;
        this.ownerId = ownerId;
        this.stackAdapter = stackAdapter;
        this.popupProjection = popupProjection;
        this.popupSlots = popupSlots;
    }

    public boolean isPopupOpen() { return popup != null; }
    public int popupSourceMenuSlot() { return popup == null ? -1 : popup.sourceMenuSlot(); }
    public UUID popupSourceItemId() { return popup == null ? null : popup.sourceItemId(); }
    public int popupPage() { return popup == null ? 0 : popup.page(); }
    public long popupGeneration() { return popupGeneration; }
    public UUID popupSessionId() { return popup == null ? null : popup.sessionId(); }
    public boolean matchesPopup(UUID sessionId, long generation) {
        return popup != null && popup.sessionId().equals(sessionId) && popup.generation() == generation;
    }

    public MatchItem validatedPopupSource(Player player) {
        if (session == null || popup == null || ownerId == null || !ownerId.equals(player.getUUID())
                || player.containerMenu != menu || !menu.isPlayerInventorySlot(popup.sourceMenuSlot())) return null;
        int inventorySlot = VeiledInventoryMenu.inventorySlot(popup.sourceMenuSlot());
        return heldSource(inventorySlot, popup.sourceItemId());
    }

    public void setPopupState(PopupStatePayload state) {
        if (state.generation() < popupGeneration) return;
        popupGeneration = state.generation();
        popup = state.open() ? new PopupSession(state.popupSessionId(), state.sourceItemId(),
            state.sourceMenuSlot(), state.page(), state.generation()) : null;
        for (int i = 0; i < POPUP_CAPACITY; i++) popupSlots[i].setPopupActive(false);
        if (popup == null) {
            clearProjection();
        } else {
            int visible = storageCells(sourceKind());
            for (int i = 0; i < visible; i++) popupSlots[i].setPopupActive(true);
        }
    }

    public PopupStatePayload togglePopup(Player player, UUID claimedItemId, int sourceMenuSlot) {
        if (session == null || ownerId == null || !ownerId.equals(player.getUUID())
                || player.containerMenu != menu || !menu.isPlayerInventorySlot(sourceMenuSlot)) return null;
        int inventorySlot = VeiledInventoryMenu.inventorySlot(sourceMenuSlot);
        MatchItem item = heldSource(inventorySlot, claimedItemId);
        if (item == null || !supportsPopup(item.definitionId())) return null;

        if (popup != null && popup.sourceItemId().equals(item.id())) {
            popupGeneration++;
            popup = null;
            clearProjection();
        } else {
            popupGeneration++;
            popup = new PopupSession(UUID.randomUUID(), item.id(), sourceMenuSlot, 0, popupGeneration);
            projectContents(item);
        }
        return currentPopupState();
    }

    private MatchItem heldSource(int inventorySlot, UUID claimedItemId) {
        ItemStack stack = inventory.getItem(inventorySlot);
        MatchItem item = stackAdapter.validate(stack, session.matchId().value(), session.items());
        if (item == null || session.items().usageScope(item.id()) != net.methanium.veiled.game.items.item.definitions.ItemUsageScope.MATCH_ITEM
                || !item.id().equals(claimedItemId)
                || !item.location().equals(new ItemLocation.Held(ownerId, inventorySlot))
                || !session.items().controls(ownerId, item.id())) return null;
        return item;
    }

    public PopupStatePayload currentPopupState() {
        return popup == null
            ? new PopupStatePayload(menu.containerId, false, null, null, -1, 0, popupGeneration)
            : new PopupStatePayload(menu.containerId, true, popup.sessionId(), popup.sourceItemId(),
                popup.sourceMenuSlot(), popup.page(), popupGeneration);
    }

    void broadcastChanges() {
        if (session == null || popup == null || sourceKind() != ItemKind.CAMERA
                || !(inventory.player instanceof ServerPlayer player) || validatedPopupSource(player) == null) return;
        UUID cameraId = popup.sourceItemId();
        double lensMinimum = -1;
        double lensMaximum = -1;
        UUID lensId = session.items().containers().itemAt(session.items(), cameraId, 0);
        if (lensId != null) {
            var lens = session.photography().lensForCamera(cameraId);
            lensMinimum = lens.minimumMm();
            lensMaximum = lens.maximumMm();
        }
        String filmType = "none";
        int exposures = -1;
        UUID filmId = session.items().containers().itemAt(session.items(), cameraId, 1);
        if (filmId != null) {
            var film = session.photography().filmState(filmId);
            filmType = film.type().name().toLowerCase(java.util.Locale.ROOT);
            exposures = film.remainingExposures();
        }
        boolean flashInstalled = false;
        UUID flashId = session.items().containers().itemAt(session.items(), cameraId, 2);
        if (flashId != null) flashInstalled = true;
        var info = new net.methanium.veiled.network.payload.inventory.CameraAttachmentInfoPayload(menu.containerId, cameraId,
            lensMinimum, lensMaximum, filmType, exposures, flashInstalled);
        if (info.equals(lastCameraInfo)) return;
        lastCameraInfo = info;
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, info);
    }

    public PopupStatePayload changePopupPage(Player player, UUID popupSessionId, long expectedGeneration, int page) {
        if (session == null || popup == null || player.containerMenu != menu
                || !ownerId.equals(player.getUUID()) || !popup.sessionId().equals(popupSessionId)
                || popup.generation() != expectedGeneration || validatedPopupSource(player) == null
                || sourceKind() != ItemKind.DOCUMENT_FOLDER
                || page < 0 || page >= 5 || page == popup.page()) return null;
        popupGeneration++;
        popup = new PopupSession(popup.sessionId(), popup.sourceItemId(), popup.sourceMenuSlot(), page, popupGeneration);
        projectContents(session.items().require(popup.sourceItemId()));
        return currentPopupState();
    }

    public PopupStatePayload closePopup() {
        if (popup == null) return currentPopupState();
        popupGeneration++;
        popup = null;
        clearProjection();
        return currentPopupState();
    }


    void projectContents(MatchItem source) {
        clearProjection();
        int visible = storageCells(source.kind());
        if (visible == 0) return;
        int start = source.kind() == ItemKind.DOCUMENT_FOLDER ? popup.page() * POPUP_CAPACITY : 0;
        int count = visible;
        for (int cell = 0; cell < count; cell++) {
            UUID itemId = session.items().containers().itemAt(session.items(), source.id(), start + cell);
            if (itemId == null) continue;
            popupProjection.setItem(cell, stackAdapter.create(session.items().require(itemId)));
        }
        for (int i = 0; i < visible; i++) popupSlots[i].setPopupActive(true);
    }

    private void clearProjection() {
        for (int i = 0; i < POPUP_CAPACITY; i++) {
            popupProjection.setItem(i, ItemStack.EMPTY);
            popupSlots[i].setPopupActive(false);
        }
    }

    ItemKind sourceKind() {
        if (popup == null) return null;
        return net.methanium.veiled.item.VeiledItems.kind(inventory.getItem(VeiledInventoryMenu.inventorySlot(popup.sourceMenuSlot())).getItem());
    }


    private boolean supportsPopup(String definitionId) {
        try {
            return session.itemSystems().definitions().require(definitionId).popup() != null;
        } catch (IllegalArgumentException unknownDefinition) {
            return false;
        }
    }

    private int storageCells(ItemKind kind) {
        if (kind == null) return 0;
        return switch (kind) {
            case CAMERA -> 3;
            case CAMERA_CASE -> 4;
            case DOCUMENT_FOLDER -> POPUP_CAPACITY;
            default -> 0;
        };
    }

}
