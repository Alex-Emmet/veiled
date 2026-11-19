package net.methanium.veiled.server.item.inventory;

import net.methanium.veiled.server.item.*;

import java.util.OptionalInt;
import java.util.UUID;
import net.methanium.veiled.item.VeiledMenuTypes;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class ObserverInventoryMenu extends AbstractContainerMenu implements InventoryChromeSlots {
    public record OpeningData(UUID roomEpoch, UUID matchId, UUID observerSessionId, UUID requestId) {
        public static final StreamCodec<RegistryFriendlyByteBuf, OpeningData> CODEC = StreamCodec.of(
            (buffer, data) -> { buffer.writeUUID(data.roomEpoch); buffer.writeUUID(data.matchId);
                buffer.writeUUID(data.observerSessionId); buffer.writeUUID(data.requestId); },
            buffer -> new OpeningData(buffer.readUUID(), buffer.readUUID(), buffer.readUUID(), buffer.readUUID()));
        public OpeningData { java.util.Objects.requireNonNull(roomEpoch); java.util.Objects.requireNonNull(matchId);
            java.util.Objects.requireNonNull(observerSessionId); java.util.Objects.requireNonNull(requestId); }
    }

    private final OpeningData openingData;

    public ObserverInventoryMenu(int id, Inventory inventory, OpeningData openingData) {
        super(VeiledMenuTypes.OBSERVER_INVENTORY, id);
        this.openingData = java.util.Objects.requireNonNull(openingData);
        for (int i = 0; i < 9; i++) addSlot(new Slot(inventory, i, 0, 0) {
            @Override public boolean mayPlace(ItemStack stack) { return false; }
            @Override public boolean mayPickup(Player player) { return false; }
        });
    }

    public OpeningData openingData() { return openingData; }
    @Override public OptionalInt hotbarIndex(int slot) { return slot >= 0 && slot < 9 ? OptionalInt.of(slot) : OptionalInt.empty(); }
    @Override public boolean offhandSlot(int slot) { return false; }
    @Override public OptionalInt armorIndex(int slot) { return OptionalInt.empty(); }
    @Override public boolean retainPosition(int slot) { return false; }
    @Override public void clicked(int slot, int button, ContainerInput input, Player player) {
        if (player instanceof ServerPlayer) broadcastFullState();
    }
    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }
    @Override public boolean stillValid(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return true;
        var manager = ServerRuntime.find(serverPlayer.level().getServer());
        return manager != null && manager.observerReferences().validInventory(serverPlayer, openingData.roomEpoch(),
            openingData.matchId(), openingData.observerSessionId());
    }
    @Override public void removed(Player player) {
        super.removed(player);
        if (player instanceof ServerPlayer serverPlayer) {
            var manager = ServerRuntime.find(serverPlayer.level().getServer());
            if (manager != null) manager.observerLifecycle().toolkit().markDirty(player.getUUID());
        }
    }
}
