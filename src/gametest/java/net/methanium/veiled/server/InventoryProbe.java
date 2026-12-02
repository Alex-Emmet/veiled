package net.methanium.veiled.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.entity.player.Inventory;

public final class InventoryProbe {
    private static ServerPlayer player;
    private static AbstractContainerMenu menu;
    private static Inventory inventory;
    private static int closes;
    private static int broadcasts;
    private static int mutations;

    private InventoryProbe() {}

    static void start(ServerPlayer target) {
        player = target;
        menu = target.inventoryMenu;
        inventory = target.getInventory();
        closes = 0;
        broadcasts = 0;
        mutations = 0;
    }

    static void stop() { player = null; menu = null; inventory = null; }
    static int closes() { return closes; }
    static int broadcasts() { return broadcasts; }
    static int mutations() { return mutations; }
    public static void close(ServerPlayer target) { if (target == player) closes++; }
    public static void broadcast(AbstractContainerMenu target) { if (target == menu) broadcasts++; }
    public static void mutation(Inventory target) { if (target == inventory) mutations++; }
}
