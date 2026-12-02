package net.methanium.veiled.server.item.inventory;

import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;
import net.methanium.veiled.server.ServerRuntime;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.item.VeiledMenuTypes;
import net.methanium.veiled.network.payload.inventory.InventoryMenuKey;
import net.methanium.veiled.network.payload.inventory.PopupStatePayload;
import net.methanium.veiled.server.item.inventory.VeiledInventoryPolicy;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ArmorSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerPlayer;

/** Persistent match inventory menu. Popup slots are reserved for the active item context. */
public final class VeiledInventoryMenu extends AbstractContainerMenu implements InventoryChromeSlots {
    public static final int HOTBAR_START = 0;
    public static final int OFFHAND_INDEX = 9;
    public static final int POPUP_START = 10;
    public static final int POPUP_CAPACITY = net.methanium.veiled.game.items.item.popup.PopupPresentation.STORAGE_PAGE_SIZE;
    public static final int ARMOR_START = POPUP_START + POPUP_CAPACITY;
    public static final int ARMOR_COUNT = 4;

    private final Inventory inventory;
    private final SimpleContainer popupProjection = new SimpleContainer(POPUP_CAPACITY);
    private final PopupSlot[] popupSlots = new PopupSlot[POPUP_CAPACITY];
    private final GameSession session;
    private final UUID ownerId;
    private final UUID openingRequestId;
    private final ItemStackAdapter stackAdapter = new ItemStackAdapter();
    private final InventoryClickCoordinator clickCoordinator = new InventoryClickCoordinator();
    private final ItemPopupSessionController popupController;

    public VeiledInventoryMenu(int containerId, Inventory inventory) {
        this(containerId, inventory, null, null, null);
    }

    public VeiledInventoryMenu(int containerId, Inventory inventory, UUID openingRequestId) {
        this(containerId, inventory, null, null, openingRequestId);
    }

    public UUID openingRequestId() { return openingRequestId; }

    public InventoryMenuKey menuKey(UUID matchId) {
        return openingRequestId == null || matchId == null ? null : new InventoryMenuKey(matchId, openingRequestId, containerId);
    }

    public InventoryMenuKey menuKey() { return menuKey(session == null ? null : session.matchId().value()); }

    public boolean matches(InventoryMenuKey key) {
        return key != null && key.equals(menuKey(key.matchId()))
            && (session == null || session.matchId().value().equals(key.matchId()));
    }

    public VeiledInventoryMenu(int containerId, Inventory inventory, GameSession session, UUID ownerId, UUID openingRequestId) {
        super(VeiledMenuTypes.INVENTORY, containerId);
        if (session != null && openingRequestId == null) throw new IllegalArgumentException("Authoritative menus need an opening identity");
        this.inventory = inventory;
        this.session = session;
        this.ownerId = ownerId;
        this.openingRequestId = openingRequestId;
        this.popupController = new ItemPopupSessionController(this, inventory, session, ownerId,
            stackAdapter, popupProjection, popupSlots);
        for (int i = 0; i < 9; i++) addSlot(new Slot(inventory, i, 0, 0));
        addSlot(new Slot(inventory, Inventory.SLOT_OFFHAND, 0, 0));
        for (int i = 0; i < POPUP_CAPACITY; i++) {
            popupSlots[i] = new PopupSlot(popupProjection, i);
            addSlot(popupSlots[i]);
        }
        addSlot(new ArmorSlot(inventory, inventory.player, EquipmentSlot.FEET,
            36, 0, 0, InventoryMenu.EMPTY_ARMOR_SLOT_BOOTS));
        addSlot(new ArmorSlot(inventory, inventory.player, EquipmentSlot.LEGS,
            37, 0, 0, InventoryMenu.EMPTY_ARMOR_SLOT_LEGGINGS));
        addSlot(new ArmorSlot(inventory, inventory.player, EquipmentSlot.CHEST,
            38, 0, 0, InventoryMenu.EMPTY_ARMOR_SLOT_CHESTPLATE));
        addSlot(new ArmorSlot(inventory, inventory.player, EquipmentSlot.HEAD,
            39, 0, 0, InventoryMenu.EMPTY_ARMOR_SLOT_HELMET));
    }

    public boolean isPlayerInventorySlot(int menuSlot) {
        return menuSlot >= HOTBAR_START && menuSlot <= OFFHAND_INDEX;
    }

    public boolean isArmorSlot(int menuSlot) {
        return menuSlot >= ARMOR_START && menuSlot < ARMOR_START + ARMOR_COUNT;
    }

    public boolean isAccessibleInventorySlot(int menuSlot) {
        return isPlayerInventorySlot(menuSlot) || isArmorSlot(menuSlot);
    }

    public boolean isPopupSlot(int menuSlot) {
        return menuSlot >= POPUP_START && menuSlot < POPUP_START + POPUP_CAPACITY;
    }

    @Override public java.util.OptionalInt hotbarIndex(int slot) {
        return slot >= HOTBAR_START && slot < OFFHAND_INDEX ? java.util.OptionalInt.of(slot - HOTBAR_START) : java.util.OptionalInt.empty();
    }
    @Override public boolean offhandSlot(int slot) { return slot == OFFHAND_INDEX; }
    @Override public java.util.OptionalInt armorIndex(int slot) {
        return isArmorSlot(slot) ? java.util.OptionalInt.of(slot - ARMOR_START) : java.util.OptionalInt.empty();
    }
    @Override public boolean retainPosition(int slot) { return isPopupSlot(slot); }

    public boolean isPopupOpen() { return popupController.isPopupOpen(); }
    public int popupSourceMenuSlot() { return popupController.popupSourceMenuSlot(); }
    public UUID popupSourceItemId() { return popupController.popupSourceItemId(); }
    public int popupPage() { return popupController.popupPage(); }
    public int popupPageCount() { return popupController.popupPageCount(); }
    public java.util.List<Integer> popupContainerSlots() { return popupController.popupContainerSlots(); }
    public long popupGeneration() { return popupController.popupGeneration(); }
    public UUID popupSessionId() { return popupController.popupSessionId(); }
    public boolean matchesPopup(UUID sessionId, long generation) { return popupController.matchesPopup(sessionId, generation); }
    public MatchItem validatedPopupSource(Player player) { return popupController.validatedPopupSource(player); }
    public void setPopupState(PopupStatePayload state) { popupController.setPopupState(state); }
    public PopupStatePayload openPopup(Player player, UUID itemId, int slot) { return popupController.openPopup(player, itemId, slot); }
    public PopupStatePayload currentPopupState() { return popupController.currentPopupState(); }
    public PopupStatePayload changePopupPage(Player player, UUID id, long generation, int page) {
        return popupController.changePopupPage(player, id, generation, page);
    }
    public PopupStatePayload closePopup() { return popupController.closePopup(); }

    @Override public void broadcastChanges() {
        super.broadcastChanges();
        if (popupController != null) popupController.broadcastChanges();
    }

    // True when the visible popup cell maps to exactly this source container cell on the current page.
    public boolean popupCellHolds(int menuSlot, MatchItem source, ItemLocation location) {
        if (!isPopupSlot(menuSlot) || source == null || !source.id().equals(popupSourceItemId())) return false;
        int containerSlot = popupController.containerSlot(source, menuSlot - POPUP_START);
        return containerSlot >= 0 && location.equals(new ItemLocation.Contained(source.id(), containerSlot));
    }

    public Slot popupSlot(int index) {
        if (index < 0 || index >= POPUP_CAPACITY) throw new IndexOutOfBoundsException(index);
        return getSlot(POPUP_START + index);
    }

    @Override
    public void clicked(int slotIndex, int button, net.minecraft.world.inventory.ContainerInput input, Player player) {
        try {
            handleClick(slotIndex, button, input, player);
        } catch (ItemCommitFailureException failure) {
            if (!(player instanceof ServerPlayer serverPlayer)) throw failure;
            ServerRuntime.get(serverPlayer.level().getServer()).recordItemCommitFault(session, failure);
        }
    }

    private void handleClick(int slotIndex, int button, net.minecraft.world.inventory.ContainerInput input, Player player) {
        if (session != null && (ownerId == null || !ownerId.equals(player.getUUID())
                || player.containerMenu != this)) return;
        if (session != null && isPopupOpen() && validatedPopupSource(player) == null) {
            closeInvalidPopup(player);
            return;
        }
        if (isPopupOpen() && (slotIndex == popupSourceMenuSlot()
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
            if (slotIndex >= 0 && isAccessibleInventorySlot(slotIndex)) clickPlayerThrow(slotIndex, button, player);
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
        if (slotIndex >= 0 && !isAccessibleInventorySlot(slotIndex)) {
            resynchronizeMenu();
            return;
        }
        ItemStack cursor = getCarried();
        ItemStack target = slotIndex < 0 ? ItemStack.EMPTY : inventory.getItem(inventorySlot(slotIndex));
        var cursorIdentity = stackIdentity(cursor);
        var targetIdentity = stackIdentity(target);
        if (cursorIdentity == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM
                || targetIdentity == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) {
            resynchronizeMenu();
            return;
        }
        boolean ordinaryCursor = cursorIdentity == ItemStackAdapter.StackIdentity.OTHER_ITEM;
        boolean ordinaryTarget = targetIdentity == ItemStackAdapter.StackIdentity.OTHER_ITEM;
        if (ordinaryCursor && ordinaryTarget) {
            super.clicked(slotIndex, button, input, player);
            resynchronizeMenu();
            return;
        }
        if (ordinaryCursor != ordinaryTarget && !cursor.isEmpty() && !target.isEmpty()) {
            resynchronizeMenu();
            return;
        }
        clickPlayerSlot(slotIndex, player);
    }

    private ItemStackAdapter.StackIdentity stackIdentity(ItemStack stack) {
        return stackAdapter.inspect(stack, session.matchId().value(), session.items()).identity();
    }

    @Override public boolean stillValid(Player player) {
        if (!player.isAlive()) return false;
        if (session == null) return true;
        if (session.findPlayer(player.getUUID()) == null) return false;
        if (player instanceof ServerPlayer serverPlayer) {
            var manager = net.methanium.veiled.server.ServerRuntime.find(serverPlayer.level().getServer());
            return manager != null && manager.playerInputsAllowed(session);
        }
        return true;
    }
    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }

    @Override
    public void removed(Player player) {
        if (player instanceof ServerPlayer serverPlayer && session != null) {
            try {
                if (!new InventoryCursorSettlement(this, inventory, session, ownerId, stackAdapter)
                    .settle(serverPlayer, authoritativeStack(getCarried(), true))) return;
            } catch (ItemCommitFailureException failure) {
                ServerRuntime.get(serverPlayer.level().getServer()).recordItemCommitFault(session, failure);
                return;
            }
        }
        super.removed(player);
    }

    private void clickPlayerSlot(int menuSlot, Player player) {
        if (session == null || ownerId == null || !ownerId.equals(player.getUUID())) return;
        ItemStack cursor = getCarried();
        ItemStack target = menuSlot < 0 ? ItemStack.EMPTY : inventory.getItem(inventorySlot(menuSlot));
        var identities = validatedPair(cursor, target);
        if (identities == null) return;
        var cursorIdentity = identities.first();
        var targetIdentity = identities.second();
        MatchItem cursorItem = cursorIdentity.item();
        MatchItem targetItem = targetIdentity.item();
        int targetInventorySlot = menuSlot < 0 ? -1 : inventorySlot(menuSlot);
        if (!heldAt(targetItem, targetInventorySlot)
                || cursorItem != null && (!session.items().controls(ownerId, cursorItem.id())
                    || !cursorItem.location().equals(new ItemLocation.Cursor(ownerId, containerId)))) {
            resynchronizeMenu();
            return;
        }
        if (menuSlot >= 0) {
            Slot destination = getSlot(menuSlot);
            if (targetItem != null && !destination.mayPickup(player)
                    || cursorItem != null && (!allowedMatchItemDestination(cursorItem.kind(), targetInventorySlot)
                        || !destination.mayPlace(cursor))) {
                resynchronizeMenu();
                return;
            }
        }
        var moves = new java.util.ArrayList<ItemMutation.Move>(2);
        try {
            if (cursorItem == null && targetItem != null) {
                moves.add(new ItemMutation.Move(targetItem.id(), new ItemLocation.Cursor(ownerId, containerId), targetItem.revision()));
                applyClickProposal(player, targetInventorySlot, ItemStack.EMPTY,
                    stackAdapter.create(targetItem), new java.util.ArrayList<ItemMutation>(moves));
            } else if (cursorItem != null && targetItem == null) {
                if (targetInventorySlot < 0) {
                    if (player instanceof ServerPlayer serverPlayer) {
                        new GroundItemInteractionService().dropCursor(serverPlayer, containerId, cursor);
                    }
                    resynchronizeMenu();
                    return;
                }
                moves.add(new ItemMutation.Move(cursorItem.id(), new ItemLocation.Held(ownerId, targetInventorySlot), cursorItem.revision()));
                applyClickProposal(player, targetInventorySlot, stackAdapter.create(cursorItem),
                    ItemStack.EMPTY, new java.util.ArrayList<ItemMutation>(moves));
            } else if (cursorItem != null) {
                moves.add(new ItemMutation.Move(cursorItem.id(), new ItemLocation.Held(ownerId, targetInventorySlot), cursorItem.revision()));
                moves.add(new ItemMutation.Move(targetItem.id(), new ItemLocation.Cursor(ownerId, containerId), targetItem.revision()));
                applyClickProposal(player, targetInventorySlot, stackAdapter.create(cursorItem),
                    stackAdapter.create(targetItem), new java.util.ArrayList<ItemMutation>(moves));
            }
            inventory.setChanged();
        } catch (ItemCommitFailureException failure) {
            throw failure;
        } catch (RuntimeException rejected) {
            // The vanilla client predicts clicks. Restoring the full menu state rejects stale or invalid moves.
        }
        resynchronizeMenu();
    }

    private static boolean allowedMatchItemDestination(ItemKind kind, int inventorySlot) {
        // Current match item kinds are not equipment.
        return VeiledInventoryPolicy.allowedSlot(inventorySlot);
    }

    private void resynchronizeMenu() {
        broadcastFullState();
    }

    private void rejectPopupInteraction(Player player, String translationKey) {
        resynchronizeMenu();
        if (!isPopupOpen() || !(player instanceof ServerPlayer serverPlayer)) return;
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(serverPlayer,
            new net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload(
                containerId, popupSessionId(), popupGeneration(), translationKey));
    }

    private static String attachmentRejectionKey(ItemKind kind) {
        return kind == ItemKind.CAMERA
            ? "screen.veiled.camera.attachment_rejected" : "screen.veiled.popup.item_rejected";
    }

    private void publishPopupState(Player player) {
        broadcastFullState();
        if (player instanceof ServerPlayer serverPlayer) {
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(serverPlayer, currentPopupState());
        }
    }

    private void closeInvalidPopup(Player player) {
        closePopup();
        publishPopupState(player);
    }

    private ItemStackAdapter.IdentityPair validatedPair(ItemStack first, ItemStack second) {
        var identities = stackAdapter.inspectCurrentPair(first, second, session.matchId().value(), session.items());
        if (identities.valid()) return identities;
        resynchronizeMenu();
        return null;
    }

    private void applyClickProposal(Player player, int inventorySlot, ItemStack resultingSlot,
            ItemStack resultingCursor, java.util.List<ItemMutation> mutations) {
        clickCoordinator.commit(session, (ServerPlayer) player, this,
            new ProposedInventoryClick(java.util.Map.of(inventorySlot, resultingSlot), resultingCursor, mutations));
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
                || isPopupOpen() && (menuSlot == popupSourceMenuSlot() || swappedMenuSlot == popupSourceMenuSlot())) {
            resynchronizeMenu();
            return;
        }
        ItemStack clicked = inventory.getItem(clickedInventorySlot);
        ItemStack swapped = inventory.getItem(swappedInventorySlot);
        var identities = validatedPair(clicked, swapped);
        if (identities == null) return;
        var clickedIdentity = identities.first();
        var swappedIdentity = identities.second();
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
        } catch (ItemCommitFailureException failure) {
            throw failure;
        } catch (RuntimeException rejected) {
            // Restore client prediction from the authoritative slots.
        }
        resynchronizeMenu();
    }

    private boolean heldAt(MatchItem item, int inventorySlot) {
        if (item == null) return true;
        return session.items().usageScope(item.id()) == net.methanium.veiled.game.items.item.definitions.ItemUsageScope.MATCH_ITEM
            && item.location().equals(new ItemLocation.Held(ownerId, inventorySlot))
            && session.items().controls(ownerId, item.id());
    }

    private void clickPlayerThrow(int menuSlot, int button, Player player) {
        if (!(player instanceof ServerPlayer serverPlayer) || session == null || ownerId == null
                || !ownerId.equals(player.getUUID()) || button < 0 || button > 1
                || !isAccessibleInventorySlot(menuSlot) || isPopupOpen() && menuSlot == popupSourceMenuSlot()) {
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
        if (isArmorSlot(menuSlot) && identity.identity() != ItemStackAdapter.StackIdentity.OTHER_ITEM) {
            resynchronizeMenu();
            return;
        }
        MatchItem item = identity.item();
        if (!heldAt(item, slot)) {
            resynchronizeMenu();
            return;
        }
        new GroundItemInteractionService().dropSlot(serverPlayer, slot, button == 1);
        resynchronizeMenu();
    }

    private void clickPopupSlot(int visibleIndex, Player player) {
        if (session == null || ownerId == null || !isPopupOpen() || !ownerId.equals(player.getUUID())
                || visibleIndex < 0 || visibleIndex >= POPUP_CAPACITY || !popupSlots[visibleIndex].isActive()) return;
        MatchItem source = validatedPopupSource(player);
        if (source == null) {
            closeInvalidPopup(player);
            return;
        }
        int absoluteSlot = popupController.containerSlot(source, visibleIndex);
        if (absoluteSlot < 0) {
            resynchronizeMenu();
            return;
        }
        UUID occupantId = session.items().containers().itemAt(session.items(), source.id(), absoluteSlot);
        MatchItem occupant = occupantId == null ? null : session.items().require(occupantId);
        MatchItem cursorItem = authoritativeStack(getCarried(), true);
        if (!getCarried().isEmpty() && cursorItem == null) { resynchronizeMenu(); return; }
        if (cursorItem == null && occupant == null) return;
        if (cursorItem != null && !session.items().containers().accepts(source.kind(), absoluteSlot, cursorItem.kind())) {
            rejectPopupInteraction(player, attachmentRejectionKey(source.kind()));
            return;
        }
        if (source.kind() == ItemKind.CAMERA && cursorItem != null) {
            try {
                session.itemSystems().photography().validateAttachment(source.id(), absoluteSlot, cursorItem.id());
            } catch (IllegalArgumentException rejected) {
                rejectPopupInteraction(player, "screen.veiled.camera.attachment_rejected");
                return;
            } catch (ItemCommitFailureException failure) {
                throw failure;
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Camera attachment validation failed: camera={}, slot={}", source.id(), absoluteSlot, failure);
                rejectPopupInteraction(player, "screen.veiled.camera.attachment_rejected");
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
            if (source.kind() == ItemKind.CAMERA && cursorItem != null) {
                session.itemSystems().photography().applyAttachmentTransaction(source.id(), absoluteSlot,
                    cursorItem.id(), moves, currentTick(player));
            } else {
                session.items().apply(moves, currentTick(player));
            }
            if (cursorItem == null) {
                setCarried(stackAdapter.create(session.items().require(occupant.id())));
            } else if (occupant == null) {
                setCarried(ItemStack.EMPTY);
            } else {
                setCarried(stackAdapter.create(session.items().require(occupant.id())));
            }
            popupController.projectContents(session.items().require(source.id()));
        } catch (IllegalArgumentException rejected) {
            popupController.projectContents(session.items().require(source.id()));
            rejectPopupInteraction(player, attachmentRejectionKey(source.kind()));
            return;
        } catch (ItemCommitFailureException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Item popup transaction failed: source={}, slot={}", source.id(), absoluteSlot, failure);
            popupController.projectContents(session.items().require(source.id()));
            rejectPopupInteraction(player, attachmentRejectionKey(source.kind()));
            return;
        }
        broadcastFullState();
    }

    private MatchItem authoritativeStack(ItemStack stack, boolean requireCursor) {
        if (stack.isEmpty()) return null;
        MatchItem item = stackAdapter.validate(stack, session.matchId().value(), session.items());
        if (item == null || session.items().usageScope(item.id()) != net.methanium.veiled.game.items.item.definitions.ItemUsageScope.MATCH_ITEM
                || !session.items().controls(ownerId, item.id())) return null;
        Long revision = stack.get(net.methanium.veiled.item.VeiledItems.ITEM_REVISION);
        if (revision == null || revision != item.revision()) return null;
        if (requireCursor && !item.location().equals(new ItemLocation.Cursor(ownerId, containerId))) return null;
        if (!requireCursor && !(item.location() instanceof ItemLocation.Held held && held.playerId().equals(ownerId))) return null;
        return item;
    }

    private long currentTick(Player player) {
        return session.currentTick();
    }

    static int inventorySlot(int menuSlot) {
        if (menuSlot >= HOTBAR_START && menuSlot < HOTBAR_START + 9) return menuSlot - HOTBAR_START;
        if (menuSlot == OFFHAND_INDEX) return Inventory.SLOT_OFFHAND;
        if (menuSlot >= ARMOR_START && menuSlot < ARMOR_START + ARMOR_COUNT) {
            return 36 + menuSlot - ARMOR_START;
        }
        throw new IllegalArgumentException("Not a player inventory slot: " + menuSlot);
    }

    final class PopupSlot extends Slot {
        private final int popupIndex;
        private boolean active;
        private PopupSlot(SimpleContainer container, int index) {
            super(container, index, 0, 0);
            popupIndex = index;
        }
        void setPopupActive(boolean active) { this.active = active; }
        @Override public boolean isActive() { return active; }
        @Override public boolean mayPlace(ItemStack stack) {
            if (!active || stack == null || stack.isEmpty() || !isPopupOpen()) return false;
            ItemKind containerKind = popupController.sourceKind();
            ItemKind itemKind = net.methanium.veiled.item.VeiledItems.kind(stack.getItem());
            var slots = popupContainerSlots();
            if (containerKind == null || itemKind == null || popupIndex >= slots.size()) return false;
            return new net.methanium.veiled.game.items.item.definitions.ItemContainerService()
                .accepts(containerKind, slots.get(popupIndex), itemKind);
        }
        @Override public boolean mayPickup(Player player) { return active; }
    }
}
