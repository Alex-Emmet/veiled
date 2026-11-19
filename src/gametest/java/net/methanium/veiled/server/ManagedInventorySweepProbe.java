package net.methanium.veiled.server;

import net.minecraft.server.level.ServerPlayer;

/** Server-thread probe for direct and scheduled inventory coordinator calls. */
public final class ManagedInventorySweepProbe {
    private static PlayerConnectionCoordinator coordinator;
    private static ServerPlayer owner;
    private static GameManager manager;
    private static volatile String screenClass = "unknown";
    private static int closes;
    private static long nextSequence;
    private static long armedSequence;
    private static boolean direct;
    private static boolean expectDirect;

    private ManagedInventorySweepProbe() {}

    public static void start(GameManager manager, ServerPlayer player) {
        if (coordinator != null) throw new IllegalStateException("Inventory sweep probe already active");
        if (!manager.installedSources() || !manager.privateWaitingRestricted(player) || !manager.worldAccess().inventoryRestricted(player)
                || manager.session() != null && manager.session().findPlayer(player.getUUID()) != null
                || manager.matchRuntime.pending() != null && manager.matchRuntime.pending().participants().contains(player.getUUID()))
            throw new AssertionError("Owner is not in the managed private waiting branch");
        ManagedInventorySweepProbe.manager = manager;
        coordinator = manager.connections;
        owner = player;
        closes = 0;
    }

    public static long armScheduled() { return arm(false); }

    public static long enforceDirectly() {
        long sequence = arm(true);
        direct = true;
        try { coordinator.enforceInventories(); }
        finally { direct = false; }
        return sequence;
    }

    private static long arm(boolean expectedDirect) {
        if (coordinator == null || armedSequence != 0) throw new IllegalStateException("Inventory sweep probe is not ready");
        expectDirect = expectedDirect;
        armedSequence = ++nextSequence;
        return armedSequence;
    }

    public static void completed(Object target) {
        if (target != coordinator || armedSequence == 0 || direct != expectDirect) return;
        long sequence = armedSequence;
        armedSequence = 0;
        InventorySweepBarrier.send(owner, sequence);
    }

    public static void screenClass(String value) { screenClass = value; }
    public static int closes() { return closes; }

    public static void closing(ServerPlayer player) {
        if (player != owner) return;
        if (player.containerMenu == player.inventoryMenu) {
            var room = manager.roomPresence.view(player);
            throw new AssertionError("Closed default inventory in stage " + room.stage() + ", scope "
                + room.surface() + ", screen " + screenClass);
        }
        closes++;
    }

    public static void stop() {
        coordinator = null;
        manager = null;
        owner = null;
        armedSequence = 0;
        direct = false;
    }
}
