package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import java.util.List;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public final class MaintenanceCommands {
    private MaintenanceCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var maintenance = Commands.literal("maintenance").requires(CommandAccess::administrator);
        maintenance.then(Commands.literal("cleanup")
            .then(Commands.literal("status").executes(context -> CommandRunner.run(context,
                "Show cleanup status", () -> showCleanupStatus(context.getSource()))))
            .then(Commands.literal("retry").requires(CommandAccess::canRetryCleanup).executes(context -> CommandRunner.run(context,
                "Retry cleanup", () -> {
                    int attempted = manager(context.getSource()).shutdownCoordinator().retryCleanupNow();
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.maintenance.retried", attempted);
                }))));
        maintenance.then(Commands.literal("map")
            .then(Commands.literal("migrate")
                .then(Commands.argument("map", com.mojang.brigadier.arguments.StringArgumentType.word())
                    .suggests(MapCommandSuggestions::suggestLegacyMapIds)
                    .executes(context -> CommandRunner.run(context, "Migrate map world", () -> {
                        var source = context.getSource();
                        String id = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "map");
                        CommandManagers.require(source).mapOperations().migrateLegacyMap(source.getPlayerOrException(), id);
                        CommandOutput.sendTranslated(source, "command.veiled.maintenance.migrating", id);
                    }))))
            .then(Commands.literal("cleanup-runtimes").executes(context -> CommandRunner.run(context,
                "Clean up map runtimes", () -> {
                    int released = CommandManagers.require(context.getSource()).mapOperations().cleanupMapRuntimes();
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.maintenance.released", released);
                }))));
        maintenance.then(Commands.literal("memory")
            .then(Commands.literal("status").executes(context -> CommandRunner.run(context,
                "Show memory status", () -> CommandOutput.sendDiagnostics(context.getSource(),
                    manager(context.getSource()).runtimeDiagnostics().memoryDiagnostics()))))
            .then(Commands.literal("mark")
                .then(Commands.argument("label", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                    .executes(context -> CommandRunner.run(context, "Record memory status", () -> {
                        String label = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "label");
                        for (String line : manager(context.getSource()).runtimeDiagnostics().memoryDiagnostics()) {
                            net.methanium.veiled.Veiled.LOGGER.info("[MEM] {} {}", label, line);
                        }
                        CommandOutput.sendTranslated(context.getSource(), "command.veiled.maintenance.memory_recorded", label);
                    })))));
        root.then(maintenance);
    }

    private static void showCleanupStatus(CommandSourceStack source) {
        GameManager manager = manager(source);
        manager.shutdownCoordinator().terminationStatus().ifPresent(status -> source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
            "Match " + status.matchId() + " termination stage=" + status.stage() + ", failures=" + status.retryFailures()
                + ", retry in " + status.nextRetryTicks() + " ticks, last failure=" + status.lastFailure()), false));
        if (manager.session() != null) source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
            "Match phase=" + manager.session().phase() + ", remaining ticks=" + manager.session().phaseTicksRemaining()
                + ", finished=" + manager.session().finished()), false);
        if (manager.shutdownCoordinator().waitingPublicationPending()) source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
            "Runtime released; waiting-state publication pending"), false);
        for (var evacuation : manager.observerLifecycle().pendingEvacuations()) source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
            "Observer evacuation match=" + evacuation.matchId() + ", player=" + evacuation.playerId()
                + ", dimension=" + evacuation.dimension() + ", online=" + evacuation.online()), false);
        var failedStart = manager.shutdownCoordinator().failedStartCleanupStatus();
        if (failedStart.isPresent()) {
            var status = failedStart.get();
            CommandOutput.sendTranslated(source, "command.veiled.maintenance.cleanup.failed_start.header");
            CommandOutput.sendTranslated(source, "command.veiled.maintenance.cleanup.failed_start.entry",
                status.matchId(), status.runtimeId(), status.failures(), status.queuedTicks(),
                status.nextRetryTicks(), valueOrNone(status.lastFailure()));
        } else CommandOutput.sendTranslated(source, "command.veiled.maintenance.cleanup.failed_start.none");
        List<GameManager.AncillaryCleanupStatus> ancillary = manager.shutdownCoordinator().ancillaryCleanupStatuses();
        if (ancillary.isEmpty()) CommandOutput.sendTranslated(source, "command.veiled.maintenance.cleanup.ancillary.none");
        else {
            CommandOutput.sendTranslated(source, "command.veiled.maintenance.cleanup.ancillary.header", ancillary.size());
            for (var status : ancillary) {
                if (!status.pendingSteps().isEmpty()) CommandOutput.sendTranslated(source,
                    "command.veiled.maintenance.cleanup.ancillary.entry", status.matchId(), status.failures(),
                    status.pendingSteps(), status.queuedTicks(), status.nextRetryTicks(), valueOrNone(status.lastFailure()));
                var journal = status.journal();
                if (journal.output() != net.methanium.veiled.game.session.state.DetachedMatchCleanup.JournalStep.NOT_REQUIRED)
                    CommandOutput.sendTranslated(source, "command.veiled.maintenance.cleanup.journal", status.matchId(),
                        journal.output(), journal.workerStopped(), journal.resources(), valueOrNone(status.lastFailure()));
            }
        }
    }

  private static net.minecraft.network.chat.Component valueOrNone(String value) {
      return value == null ? net.minecraft.network.chat.Component.translatable("command.veiled.none")
          : net.minecraft.network.chat.Component.literal(value);
  }
    private static GameManager manager(CommandSourceStack source) { return ServerRuntime.get(source.getServer()); }
}
