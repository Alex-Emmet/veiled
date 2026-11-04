package net.methanium.veiled.server.item;

import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.item.ItemMutation;
import net.methanium.veiled.game.item.MatchItem;
import net.methanium.veiled.item.VeiledMenuTypes;
import net.methanium.veiled.network.payload.inventory.PopupStatePayload;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;

/** Persistent match inventory menu. Popup slots are reserved for the active item context. */
public final class VeiledInventoryMenu extends AbstractContainerMenu {
    public static final int HOTBAR_START = 0;
    public static final int OFFHAND_INDEX = 9;
    public static final int POPUP_START = 10;
    public static final int POPUP_CAPACITY = 6;

    private final Inventory inventory;
    private final SimpleContainer popupProjection = new SimpleContainer(POPUP_CAPACITY);
    private final PopupSlot[] popupSlots = new PopupSlot[POPUP_CAPACITY];
    private final GameSession session;
    private final UUID ownerId;
    private final ItemStackAdapter stackAdapter = new ItemStackAdapter();
    private final InventoryClickCoordinator clickCoordinator = new InventoryClickCoordinator();
    private PopupSession popup;
    private long popupGeneration;

    public VeiledInventoryMenu(int containerId, Inventory inventory) {
        this(containerId, inventory, null, null);
    }

    public VeiledInventoryMenu(int containerId, Inventory inventory, GameSession session, UUID ownerId) {
        super(VeiledMenuTypes.INVENTORY, containerId);
        this.inventory = inventory;
        this.session = session;
        this.ownerId = ownerId;
        for (int i = 0; i < 9; i++) addSlot(new Slot(inventory, i, 0, 0));
        addSlot(new Slot(inventory, Inventory.SLOT_OFFHAND, 0, 0));
        for (int i = 0; i < POPUP_CAPACITY; i++) {
            popupSlots[i] = new PopupSlot(popupProjection, i);
            addSlot(popupSlots[i]);
        }
    }

    public boolean isPlayerInventorySlot(int menuSlot) {
        return menuSlot >= HOTBAR_START && menuSlot <= OFFHAND_INDEX;
    }

    public boolean isPopupSlot(int menuSlot) {
        return menuSlot >= POPUP_START && menuSlot < POPUP_START + POPUP_CAPACITY;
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
                || player.containerMenu != this) return null;
        int inventorySlot = inventorySlot(popup.sourceMenuSlot());
        ItemStack stack = inventory.getItem(inventorySlot);
        MatchItem item = stackAdapter.validate(stack, session.matchId().value(), session.items());
        if (item == null || !item.id().equals(popup.sourceItemId())
                || !item.location().equals(new ItemLocation.Held(ownerId, inventorySlot))
                || !session.items().controls(ownerId, item.id())) return null;
        return item;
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
                || player.containerMenu != this || !isPlayerInventorySlot(sourceMenuSlot)) return null;
        int inventorySlot = inventorySlot(sourceMenuSlot);
        ItemStack stack = inventory.getItem(inventorySlot);
        MatchItem item = stackAdapter.validate(stack, session.matchId().value(), session.items());
        if (item == null || !item.id().equals(claimedItemId)
                || !item.location().equals(new ItemLocation.Held(ownerId, inventorySlot))
                || !session.items().controls(ownerId, item.id()) || !supportsPopup(item.definitionId())) return null;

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

    public PopupStatePayload currentPopupState() {
        return popup == null
            ? new PopupStatePayload(containerId, false, null, null, -1, 0, popupGeneration)
            : new PopupStatePayload(containerId, true, popup.sessionId(), popup.sourceItemId(),
                popup.sourceMenuSlot(), popup.page(), popupGeneration);
    }

    public PopupStatePayload changePopupPage(Player player, UUID popupSessionId, long expectedGeneration, int page) {
        if (session == null || popup == null || player.containerMenu != this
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

    public Slot popupSlot(int index) {
        if (index < 0 || index >= POPUP_CAPACITY) throw new IndexOutOfBoundsException(index);
        return getSlot(POPUP_START + index);
    }

    @Override
    public void clicked(int slotIndex, int button, net.minecraft.world.inventory.ContainerInput input, Player player) {
        if (popup != null && validatedPopupSource(player) == null) {
            closePopup();
            resynchronizeMenu();
            return;
        }
        if (popup != null && (slotIndex == popup.sourceMenuSlot()
                || input == net.minecraft.world.inventory.ContainerInput.PICKUP_ALL)) {
            resynchronizeMenu();
            return;
        }
        if (session == null) {
            super.clicked(slotIndex, button, input, player);
            return;
        }
        if (input == net.minecraft.world.inventory.ContainerInput.SWAP) {
            if (slotIndex >= 0 && isPlayerInventorySlot(slotIndex)) clickPlayerSwap(slotIndex, button, player);
            else resynchronizeMenu();
            return;
        }
        if (input == net.minecraft.world.inventory.ContainerInput.THROW) {
            if (slotIndex >= 0 && isPlayerInventorySlot(slotIndex)) clickPlayerThrow(slotIndex, button, player);
            else resynchronizeMenu();
            return;
        }
        if (input != net.minecraft.world.inventory.ContainerInput.PICKUP) {
            resynchronizeMenu();
            return;
        }
        if (isPopupSlot(slotIndex)) {
            clickPopupSlot(slotIndex - POPUP_START, player);
            return;
        }
        if (slotIndex >= POPUP_START) return;
        if (slotIndex < 0 || isPlayerInventorySlot(slotIndex)) {
            clickPlayerSlot(slotIndex, player);
        }
    }

    @Override public boolean stillValid(Player player) {
        return player.isAlive() && (session == null || session.findPlayer(player.getUUID()) != null);
    }
    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }

    @Override
    public void removed(Player player) {
        if (player instanceof ServerPlayer serverPlayer && session != null) settleCursor(serverPlayer);
        super.removed(player);
    }

    private void clickPlayerSlot(int menuSlot, Player player) {
        if (session == null || ownerId == null || !ownerId.equals(player.getUUID())) return;
        ItemStack cursor = getCarried();
        ItemStack target = menuSlot < 0 ? ItemStack.EMPTY : inventory.getItem(inventorySlot(menuSlot));
        var cursorIdentity = stackAdapter.inspectCurrent(cursor, session.matchId().value(), session.items());
        var targetIdentity = stackAdapter.inspectCurrent(target, session.matchId().value(), session.items());
        if (cursorIdentity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM
                || targetIdentity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) {
            resynchronizeMenu();
            return;
        }
        MatchItem cursorItem = cursorIdentity.item();
        MatchItem targetItem = targetIdentity.item();
        if (cursorIdentity.identity() == ItemStackAdapter.StackIdentity.OTHER_ITEM
                && targetIdentity.identity() == ItemStackAdapter.StackIdentity.OTHER_ITEM) {
            if (menuSlot >= 0 && !isPlayerInventorySlot(menuSlot)) {
                resynchronizeMenu();
                return;
            }
            super.clicked(menuSlot, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
            return;
        }
        int targetInventorySlot = menuSlot < 0 ? -1 : inventorySlot(menuSlot);
        if (targetItem != null && (!(targetItem.location() instanceof ItemLocation.Held held)
                || !held.playerId().equals(ownerId) || held.slot() != targetInventorySlot)) return;
        var moves = new java.util.ArrayList<ItemMutation.Move>(2);
        try {
            if (cursorIdentity.identity() == ItemStackAdapter.StackIdentity.OTHER_ITEM
                    && targetIdentity.identity() == ItemStackAdapter.StackIdentity.MATCH_ITEM) {
                if (targetInventorySlot < 0) {
                    resynchronizeMenu();
                    return;
                }
                ItemStack ordinaryCursor = cursor.copy();
                moves.add(new ItemMutation.Move(targetItem.id(),
                    new ItemLocation.Cursor(ownerId, containerId), targetItem.revision()));
                applyClickProposal(player, targetInventorySlot, ordinaryCursor,
                    stackAdapter.create(targetItem), new java.util.ArrayList<ItemMutation>(moves));
            } else if (cursorIdentity.identity() == ItemStackAdapter.StackIdentity.MATCH_ITEM
                    && targetIdentity.identity() == ItemStackAdapter.StackIdentity.OTHER_ITEM) {
                if (targetInventorySlot < 0) {
                    resynchronizeMenu();
                    return;
                }
                ItemStack ordinaryTarget = target.copy();
                moves.add(new ItemMutation.Move(cursorItem.id(),
                    new ItemLocation.Held(ownerId, targetInventorySlot), cursorItem.revision()));
                applyClickProposal(player, targetInventorySlot, stackAdapter.create(cursorItem),
                    ordinaryTarget, new java.util.ArrayList<ItemMutation>(moves));
            } else if (cursorItem == null && targetItem != null) {
                moves.add(new ItemMutation.Move(targetItem.id(), new ItemLocation.Cursor(ownerId, containerId), targetItem.revision()));
                applyClickProposal(player, targetInventorySlot, ItemStack.EMPTY,
                    stackAdapter.create(targetItem), new java.util.ArrayList<ItemMutation>(moves));
            } else if (cursorItem != null && targetItem == null) {
                if (targetInventorySlot < 0) {
                    dropCursorItem(player, cursorItem);
                    return;
                }
                moves.add(new ItemMutation.Move(cursorItem.id(), new ItemLocation.Held(ownerId, targetInventorySlot), cursorItem.revision()));
                applyClickProposal(player, targetInventorySlot, stackAdapter.create(cursorItem),
                    ItemStack.EMPTY, new java.util.ArrayList<ItemMutation>(moves));
            } else if (cursorItem != null) {
                if (targetInventorySlot < 0) return;
                moves.add(new ItemMutation.Move(cursorItem.id(), new ItemLocation.Held(ownerId, targetInventorySlot), cursorItem.revision()));
                moves.add(new ItemMutation.Move(targetItem.id(), new ItemLocation.Cursor(ownerId, containerId), targetItem.revision()));
                applyClickProposal(player, targetInventorySlot, stackAdapter.create(cursorItem),
                    stackAdapter.create(targetItem), new java.util.ArrayList<ItemMutation>(moves));
            }
            inventory.setChanged();
        } catch (RuntimeException rejected) {
            // The vanilla client predicts clicks. Restoring the full menu state rejects stale or invalid moves.
        }
        resynchronizeMenu();
    }

    private void resynchronizeMenu() {
        broadcastFullState();
    }

    private void applyClickProposal(Player player, int inventorySlot, ItemStack resultingSlot,
            ItemStack resultingCursor, java.util.List<ItemMutation> mutations) {
        clickCoordinator.commit(session, (ServerPlayer) player, this,
            new ProposedInventoryClick(java.util.Map.of(inventorySlot, resultingSlot), resultingCursor, mutations));
    }

    private void dropCursorItem(Player player, MatchItem item) {
        UUID entityId = UUID.randomUUID();
        try {
            MatchItem moved = session.items().moveFromSystem(item.id(), new ItemLocation.Ground(entityId),
                currentTick(player));
            ItemEntity entity = new ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(),
                stackAdapter.create(moved));
            entity.setUUID(entityId);
            entity.setUnlimitedLifetime();
            if (player.level().addFreshEntity(entity)) {
                setCarried(ItemStack.EMPTY);
            } else {
                MatchItem current = session.items().require(item.id());
                MatchItem restored = session.items().moveFromSystem(item.id(),
                    new ItemLocation.Cursor(ownerId, containerId), currentTick(player));
                setCarried(stackAdapter.create(restored));
            }
        } catch (RuntimeException rejected) {
            setCarried(stackAdapter.refresh(getCarried(), session.matchId().value(), session.items()));
        }
        resynchronizeMenu();
    }

    private void clickPlayerSwap(int menuSlot, int button, Player player) {
        if (session == null || ownerId == null || !ownerId.equals(player.getUUID())) return;
        int clickedInventorySlot = inventorySlot(menuSlot);
        int swappedInventorySlot = button == Inventory.SLOT_OFFHAND ? Inventory.SLOT_OFFHAND
            : button >= 0 && button < 9 ? button : -1;
        if (swappedInventorySlot < 0) {
            resynchronizeMenu();
            return;
        }
        int swappedMenuSlot = swappedInventorySlot == Inventory.SLOT_OFFHAND
            ? OFFHAND_INDEX : swappedInventorySlot;
        if (clickedInventorySlot == swappedInventorySlot
                || popup != null && (menuSlot == popup.sourceMenuSlot() || swappedMenuSlot == popup.sourceMenuSlot())) {
            resynchronizeMenu();
            return;
        }
        ItemStack clicked = inventory.getItem(clickedInventorySlot);
        ItemStack swapped = inventory.getItem(swappedInventorySlot);
        var clickedIdentity = stackAdapter.inspectCurrent(clicked, session.matchId().value(), session.items());
        var swappedIdentity = stackAdapter.inspectCurrent(swapped, session.matchId().value(), session.items());
        if (clickedIdentity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM
                || swappedIdentity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) {
            resynchronizeMenu();
            return;
        }
        MatchItem clickedItem = clickedIdentity.item();
        MatchItem swappedItem = swappedIdentity.item();
        if (!heldAt(clickedItem, clickedInventorySlot) || !heldAt(swappedItem, swappedInventorySlot)) {
            resynchronizeMenu();
            return;
        }
        if (clickedItem == null && swappedItem == null) {
            super.clicked(menuSlot, button, net.minecraft.world.inventory.ContainerInput.SWAP, player);
            return;
        }
        var moves = new java.util.ArrayList<ItemMutation.Move>(2);
        if (clickedItem != null) moves.add(new ItemMutation.Move(clickedItem.id(),
            new ItemLocation.Held(ownerId, swappedInventorySlot), clickedItem.revision()));
        if (swappedItem != null) moves.add(new ItemMutation.Move(swappedItem.id(),
            new ItemLocation.Held(ownerId, clickedInventorySlot), swappedItem.revision()));
        try {
            clickCoordinator.commit(session, (ServerPlayer) player, this,
                new ProposedInventoryClick(java.util.Map.of(clickedInventorySlot, swapped.copy(),
                    swappedInventorySlot, clicked.copy()), getCarried(), new java.util.ArrayList<ItemMutation>(moves)));
        } catch (RuntimeException rejected) {
            // Restore client prediction from the authoritative slots.
        }
        resynchronizeMenu();
    }

    private boolean heldAt(MatchItem item, int inventorySlot) {
        if (item == null) return true;
        return item.location().equals(new ItemLocation.Held(ownerId, inventorySlot))
            && session.items().controls(ownerId, item.id());
    }

    private void clickPlayerThrow(int menuSlot, int button, Player player) {
        if (session == null || ownerId == null || !ownerId.equals(player.getUUID()) || button < 0 || button > 1) {
            resynchronizeMenu();
            return;
        }
        int slot = inventorySlot(menuSlot);
        ItemStack represented = inventory.getItem(slot);
        var identity = stackAdapter.inspectCurrent(represented, session.matchId().value(), session.items());
        if (identity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) {
            resynchronizeMenu();
            return;
        }
        if (identity.identity() == ItemStackAdapter.StackIdentity.OTHER_ITEM) {
            super.clicked(menuSlot, button, net.minecraft.world.inventory.ContainerInput.THROW, player);
            return;
        }
        MatchItem item = identity.item();
        if (!heldAt(item, slot)) {
            resynchronizeMenu();
            return;
        }
        UUID entityId = UUID.randomUUID();
        try {
            MatchItem moved = session.items().moveFromSystem(item.id(), new ItemLocation.Ground(entityId), currentTick(player));
            inventory.setItem(slot, ItemStack.EMPTY);
            ItemEntity entity = new ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(),
                stackAdapter.create(moved));
            entity.setUUID(entityId);
            entity.setUnlimitedLifetime();
            if (!player.level().addFreshEntity(entity)) {
                MatchItem current = session.items().require(item.id());
                MatchItem restored = session.items().moveFromSystem(item.id(), new ItemLocation.Held(ownerId, slot),
                    currentTick(player));
                inventory.setItem(slot, stackAdapter.create(restored));
            }
            inventory.setChanged();
        } catch (RuntimeException rejected) {
            // Reject the predicted drop and leave the committed slot unchanged.
        }
        resynchronizeMenu();
    }

    private void clickPopupSlot(int visibleIndex, Player player) {
        if (session == null || ownerId == null || popup == null || !ownerId.equals(player.getUUID())
                || visibleIndex >= POPUP_CAPACITY || !popupSlots[visibleIndex].isActive()) return;
        MatchItem source = validatedPopupSource(player);
        if (source == null) {
            broadcastFullState();
            return;
        }
        int absoluteSlot = (source.kind() == ItemKind.DOCUMENT_FOLDER ? popup.page() * POPUP_CAPACITY : 0) + visibleIndex;
        UUID occupantId = session.items().containers().itemAt(session.items(), source.id(), absoluteSlot);
        MatchItem occupant = occupantId == null ? null : session.items().require(occupantId);
        MatchItem cursorItem = authoritativeStack(getCarried(), true);
        if (!getCarried().isEmpty() && cursorItem == null) return;
        if (cursorItem == null && occupant == null) return;
        if (cursorItem != null && !session.items().containers().accepts(source.kind(), absoluteSlot, cursorItem.kind())) return;
        if (source.kind() == ItemKind.CAMERA && cursorItem != null) {
            try {
                session.itemSystems().photography().validateAttachment(source.id(), absoluteSlot, cursorItem.id());
            } catch (RuntimeException rejected) {
                return;
            }
        }

        var moves = new java.util.ArrayList<ItemMutation.Move>(2);
        if (cursorItem == null) {
            moves.add(new ItemMutation.Move(occupant.id(), new ItemLocation.Cursor(ownerId, containerId), occupant.revision()));
        } else {
            moves.add(new ItemMutation.Move(cursorItem.id(), new ItemLocation.Contained(source.id(), absoluteSlot), cursorItem.revision()));
            if (occupant != null) moves.add(new ItemMutation.Move(occupant.id(), new ItemLocation.Cursor(ownerId, containerId), occupant.revision()));
        }
        try {
            session.items().apply(moves, currentTick(player));
            if (cursorItem == null) {
                setCarried(stackAdapter.create(session.items().require(occupant.id())));
            } else if (occupant == null) {
                setCarried(ItemStack.EMPTY);
            } else {
                setCarried(stackAdapter.create(session.items().require(occupant.id())));
            }
            if (source.kind() == ItemKind.CAMERA && cursorItem != null) {
                session.itemSystems().photography().installAttachment(source.id(), absoluteSlot,
                    cursorItem.id());
            }
            projectContents(session.items().require(source.id()));
        } catch (RuntimeException rejected) {
            // Keep the open popup and resynchronize the cursor and storage projection.
            projectContents(session.items().require(source.id()));
        }
        broadcastFullState();
    }

    private MatchItem authoritativeStack(ItemStack stack, boolean requireCursor) {
        if (stack.isEmpty()) return null;
        MatchItem item = stackAdapter.validate(stack, session.matchId().value(), session.items());
        if (item == null || !session.items().controls(ownerId, item.id())) return null;
        Long revision = stack.get(net.methanium.veiled.item.VeiledItems.ITEM_REVISION);
        if (revision == null || revision != item.revision()) return null;
        if (requireCursor && !item.location().equals(new ItemLocation.Cursor(ownerId, containerId))) return null;
        if (!requireCursor && !(item.location() instanceof ItemLocation.Held held && held.playerId().equals(ownerId))) return null;
        return item;
    }

    private void settleCursor(ServerPlayer player) {
        MatchItem item = authoritativeStack(getCarried(), true);
        if (item == null) return;
        int freeSlot = -1;
        for (int index = 0; index < 9; index++) {
            if (inventory.getItem(index).isEmpty()) { freeSlot = index; break; }
        }
        if (freeSlot < 0 && inventory.getItem(Inventory.SLOT_OFFHAND).isEmpty()) freeSlot = Inventory.SLOT_OFFHAND;
        if (freeSlot >= 0) {
            session.items().apply(java.util.List.of(new ItemMutation.Move(item.id(),
                new ItemLocation.Held(ownerId, freeSlot), item.revision())), currentTick(player));
            inventory.setItem(freeSlot, stackAdapter.create(session.items().require(item.id())));
            setCarried(ItemStack.EMPTY);
            return;
        }
        UUID entityId = UUID.randomUUID();
        session.items().apply(java.util.List.of(new ItemMutation.Move(item.id(),
            new ItemLocation.Ground(entityId), item.revision())), currentTick(player));
        ItemEntity entity = new ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(),
            stackAdapter.create(session.items().require(item.id())));
        entity.setUUID(entityId);
        entity.setUnlimitedLifetime();
        if (player.level().addFreshEntity(entity)) {
            setCarried(ItemStack.EMPTY);
        } else {
            MatchItem current = session.items().require(item.id());
            session.items().apply(java.util.List.of(new ItemMutation.Move(item.id(),
                new ItemLocation.Cursor(ownerId, containerId), current.revision())), currentTick(player));
            setCarried(stackAdapter.create(session.items().require(item.id())));
        }
    }

    private static long currentTick(Player player) {
        return ((ServerPlayer) player).level().getServer().getTickCount();
    }

    private void projectContents(MatchItem source) {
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

    private ItemKind sourceKind() {
        if (popup == null) return null;
        return net.methanium.veiled.item.VeiledItems.kind(inventory.getItem(inventorySlot(popup.sourceMenuSlot())).getItem());
    }

    private static int inventorySlot(int menuSlot) {
        return menuSlot == OFFHAND_INDEX ? Inventory.SLOT_OFFHAND : menuSlot;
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
            case DOCUMENT_FOLDER -> POPUP_CAPACITY;
            default -> 0;
        };
    }

    private final class PopupSlot extends Slot {
        private final int popupIndex;
        private boolean active;
        private PopupSlot(SimpleContainer container, int index) {
            super(container, index, 0, 0);
            popupIndex = index;
        }
        private void setPopupActive(boolean active) { this.active = active; }
        @Override public boolean isActive() { return active; }
        @Override public boolean mayPlace(ItemStack stack) {
            if (!active || stack == null || stack.isEmpty() || popup == null) return false;
            ItemKind containerKind = sourceKind();
            ItemKind itemKind = net.methanium.veiled.item.VeiledItems.kind(stack.getItem());
            if (containerKind == null || itemKind == null) return false;
            int absoluteSlot = (containerKind == ItemKind.DOCUMENT_FOLDER ? popup.page() * POPUP_CAPACITY : 0) + popupIndex;
            return new net.methanium.veiled.game.item.ItemContainerService()
                .accepts(containerKind, absoluteSlot, itemKind);
        }
        @Override public boolean mayPickup(Player player) { return active; }
    }
}
