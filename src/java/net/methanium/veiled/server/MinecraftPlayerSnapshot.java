package net.methanium.veiled.server;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

public final class MinecraftPlayerSnapshot {
    private final GameType gameMode;
    private final int selectedSlot;
    private final List<ItemStack> inventory;

    private MinecraftPlayerSnapshot(GameType gameMode, int selectedSlot, List<ItemStack> inventory) {
        this.gameMode = gameMode;
        this.selectedSlot = selectedSlot;
        this.inventory = inventory;
    }

    public static MinecraftPlayerSnapshot capture(ServerPlayer player) {
        List<ItemStack> inventory = new ArrayList<>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            inventory.add(player.getInventory().getItem(slot).copy());
        }
        return new MinecraftPlayerSnapshot(
            player.gameMode(), player.getInventory().getSelectedSlot(), List.copyOf(inventory));
    }

    public void restore(ServerPlayer player) {
        player.setGameMode(gameMode);
        for (int slot = 0; slot < inventory.size(); slot++) {
            player.getInventory().setItem(slot, inventory.get(slot).copy());
        }
        player.getInventory().setSelectedSlot(selectedSlot);
    }
}
