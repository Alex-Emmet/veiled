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
    private int popupPageCount = 1;
    private java.util.List<Integer> popupContainerSlots = java.util.List.of();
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
    public int popupPageCount() { return popupPageCount; }
    public java.util.List<Integer> popupContainerSlots() { return popupContainerSlots; }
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
            return;
        }
        popupPageCount = state.pageCount();
        popupContainerSlots = state.containerSlots();
        for (int i = 0; i < popupContainerSlots.size(); i++) popupSlots[i].setPopupActive(true);
    }

    // Opening the already-open source keeps it open; closing is a separate command.
    public PopupStatePayload openPopup(Player player, UUID claimedItemId, int sourceMenuSlot) {
        if (session == null || ownerId == null || !ownerId.equals(player.getUUID())
                || player.containerMenu != menu || !menu.isPlayerInventorySlot(sourceMenuSlot)) return null;
        int inventorySlot = VeiledInventoryMenu.inventorySlot(sourceMenuSlot);
        MatchItem item = heldSource(inventorySlot, claimedItemId);
        if (item == null || !supportsPopup(item.definitionId())) return null;
        if (popup != null && popup.sourceItemId().equals(item.id()) && popup.sourceMenuSlot() == sourceMenuSlot) {
            return currentPopupState();
        }

        popupGeneration++;
        popup = new PopupSession(UUID.randomUUID(), item.id(), sourceMenuSlot, 0, popupGeneration);
        projectContents(item);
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
            ? PopupStatePayload.closed(menu.menuKey(), popupGeneration)
            : new PopupStatePayload(menu.menuKey(), true, popup.sessionId(), popup.sourceItemId(),
                popup.sourceMenuSlot(), popup.page(), popupPageCount, popupContainerSlots, popupGeneration);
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
                || popup.generation() != expectedGeneration) return null;
        MatchItem source = validatedPopupSource(player);
        if (source != null && page == popup.page()) return currentPopupState();
        if (source == null || page < 0 || page >= popupPageCount || storagePage(source, page) == null) return null;
        popupGeneration++;
        popup = new PopupSession(popup.sessionId(), popup.sourceItemId(), popup.sourceMenuSlot(), page, popupGeneration);
        projectContents(source);
        return currentPopupState();
    }

    // Absolute container slot behind a visible popup cell on the current authoritative page, or -1.
    int containerSlot(MatchItem source, int visibleIndex) {
        ContainerPage page = storagePage(source, popupPage());
        return page == null || visibleIndex < 0 || visibleIndex >= page.slots().size()
            ? -1 : page.slots().get(visibleIndex).slot();
    }

    private ContainerPage storagePage(MatchItem source, int page) {
        if (session.itemSystems().definitions().require(source.definitionId()).container() == null) return null;
        return session.items().containers().page(session.items(), source.id(), page, POPUP_CAPACITY);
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
        ContainerPage page = storagePage(source, popup.page());
        if (page == null) return;
        popupPageCount = page.pageCount();
        popupContainerSlots = page.slots().stream().map(ContainerPage.SlotView::slot).toList();
        for (int visible = 0; visible < page.slots().size(); visible++) {
            UUID itemId = page.slots().get(visible).itemId();
            if (itemId != null) popupProjection.setItem(visible, stackAdapter.create(session.items().require(itemId)));
            popupSlots[visible].setPopupActive(true);
        }
    }

    private void clearProjection() {
        popupPageCount = 1;
        popupContainerSlots = java.util.List.of();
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

}
