package net.methanium.veiled.server;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.command.CommandAccess;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;

/** Refreshes the client tree only when its command capabilities change. */
final class CommandVisibilitySynchronizer {
    private final Map<UUID, List<Boolean>> snapshots = new HashMap<>();

    static List<Boolean> snapshot(CommandSourceStack source) {
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.COMMAND_CAPABILITIES)) {
            if (!CommandAccess.administrator(source)) return java.util.Collections.nCopies(14, false);
            var manager = ServerRuntime.find(source.getServer());
            if (manager == null) return List.of(true, false, false, false, false, false, false,
                false, false, false, false, false, false, false);
            var player = source.getPlayer();
            var availability = manager.administrationAvailability(player == null ? null : player.getUUID());
            boolean playerSource = source.getEntity() instanceof net.minecraft.server.level.ServerPlayer;
            return List.of(true, availability.canStartMatch(), availability.canStopMatch(),
                manager.canForceNightProgress(), playerSource && availability.canOpenEditor(),
                playerSource && availability.canModifyEditor(), playerSource && availability.canInspectEditor(),
                playerSource && availability.canCancelEditor(), playerSource && availability.canOpenPreview(),
                playerSource && availability.canExitPreview(), availability.canConfigureWaiting(),
                availability.pendingCleanup(), manager.canReloadMaps(), manager.canDeleteMapNow());
        }
    }

    void synchronize(MinecraftServer server) {
        var online = new HashSet<UUID>();
        for (var player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            synchronize(player);
        }
        snapshots.keySet().retainAll(online);
    }

    void synchronize(net.minecraft.server.level.ServerPlayer player) {
        var current = snapshot(player.createCommandSourceStack());
        if (!current.equals(snapshots.put(player.getUUID(), current)))
            player.level().getServer().getCommands().sendCommands(player);
    }
}
