package net.methanium.veiled.server.presentation;

import net.methanium.veiled.server.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.command.CommandAccess;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;

/** Refreshes the client tree only when its command capabilities change. */
public final class CommandVisibilitySynchronizer {
    private final Map<UUID, List<Boolean>> snapshots = new HashMap<>();

    public static List<Boolean> snapshot(CommandSourceStack source) {
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.COMMAND_CAPABILITIES)) {
            boolean admin = CommandAccess.administrator(source);
            var capabilities = new java.util.ArrayList<Boolean>();
            capabilities.add(net.methanium.veiled.server.admin.AdminAuthority.mayManageNextAssignments(source));
            capabilities.add(CommandAccess.canEditNextAssignments(source));
            capabilities.add(CommandAccess.canMutateMatch(source));
            capabilities.add(CommandAccess.canSkipPhase(source));
            capabilities.add(CommandAccess.canSkipNightPlayer(source));
            capabilities.add(CommandAccess.canExtendDiscussion(source));
            capabilities.add(CommandAccess.canSetRole(source));
            capabilities.add(CommandAccess.canPauseMatch(source));
            capabilities.add(CommandAccess.canResumeMatch(source));
            capabilities.add(CommandAccess.canReturnPlayer(source));
            capabilities.add(CommandAccess.canTerminateFailedMatch(source));
            capabilities.add(CommandAccess.canCheckMatch(source));
            if (!admin) {
                capabilities.addAll(java.util.Collections.nCopies(14, false));
                return List.copyOf(capabilities);
            }
            var manager = ServerRuntime.find(source.getServer());
            if (manager == null) {
                capabilities.add(true);
                capabilities.addAll(java.util.Collections.nCopies(13, false));
                return List.copyOf(capabilities);
            }
            var player = source.getPlayer();
            var availability = manager.setupAccess().administrationAvailability(player == null ? null : player.getUUID());
            boolean playerSource = source.getEntity() instanceof net.minecraft.server.level.ServerPlayer;
            capabilities.addAll(List.of(true, availability.canStartMatch(), availability.canStopMatch(),
                manager.matchAdministration().canForceNightProgress(), playerSource && availability.canOpenEditor(),
                playerSource && availability.canModifyEditor(), playerSource && availability.canInspectEditor(),
                playerSource && availability.canCancelEditor(), playerSource && availability.canOpenPreview(),
                playerSource && availability.canExitPreview(), availability.canConfigureWaiting(),
                availability.pendingCleanup(), manager.mapOperations().canReloadMaps(), manager.mapOperations().canDeleteMapNow()));
            return List.copyOf(capabilities);
        }
    }

    public void synchronize(MinecraftServer server) {
        var online = new HashSet<UUID>();
        for (var player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            synchronize(player);
        }
        snapshots.keySet().retainAll(online);
    }

    public void synchronize(net.minecraft.server.level.ServerPlayer player) {
        var current = snapshot(player.createCommandSourceStack());
        if (!current.equals(snapshots.put(player.getUUID(), current)))
            player.level().getServer().getCommands().sendCommands(player);
    }
}
