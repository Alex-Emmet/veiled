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
        return List.of(CommandAccess.administrator(source),
            CommandAccess.canStartMatch(source), CommandAccess.canStopMatch(source),
            CommandAccess.canForceNightProgress(source), CommandAccess.canOpenEditor(source),
            CommandAccess.canModifyEditor(source), CommandAccess.canInspectEditor(source),
            CommandAccess.canCancelEditor(source), CommandAccess.canOpenPreview(source),
            CommandAccess.canExitPreview(source), CommandAccess.canConfigureWaiting(source),
            CommandAccess.canRetryCleanup(source), CommandAccess.canReloadMaps(source),
            CommandAccess.canDeleteMap(source));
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
