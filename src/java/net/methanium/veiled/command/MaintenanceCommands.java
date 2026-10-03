package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MaintenanceCommands {
    private MaintenanceCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var maintenance = Commands.literal("maintenance").requires(CommandAccess::administrator);
        maintenance.then(Commands.literal("cleanup")
            .then(Commands.literal("status").executes(context -> CommandRunner.run(context,
                "Show cleanup status", () -> showCleanupStatus(context.getSource()))))
            .then(Commands.literal("retry").executes(context -> CommandRunner.run(context,
                "Retry cleanup", () -> {
                    int attempted = manager(context.getSource()).retryCleanupNow();
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.maintenance.retried", attempted);
                }))));
        maintenance.then(Commands.literal("map")
            .then(Commands.literal("migrate")
                .then(Commands.argument("map", com.mojang.brigadier.arguments.StringArgumentType.word())
                    .suggests(MapCommandSuggestions::suggestLegacyMapIds)
                    .executes(context -> CommandRunner.run(context, "Migrate map world", () -> {
                        var source = context.getSource();
                        String id = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "map");
                        CommandManagers.require(source).migrateLegacyMap(source.getPlayerOrException(), id);
                        CommandOutput.sendTranslated(source, "command.veiled.maintenance.migrating", id);
                    }))))
            .then(Commands.literal("cleanup-runtimes").executes(context -> CommandRunner.run(context,
                "Clean up map runtimes", () -> {
                    int released = CommandManagers.require(context.getSource()).cleanupMapRuntimes();
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.maintenance.released", released);
                }))));
        maintenance.then(Commands.literal("memory")
            .then(Commands.literal("status").executes(context -> CommandRunner.run(context,
                "Show memory status", () -> CommandOutput.send(context.getSource(),
                    manager(context.getSource()).memoryDiagnostics()))))
            .then(Commands.literal("mark")
                .then(Commands.argument("label", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                    .executes(context -> CommandRunner.run(context, "Record memory status", () -> {
                        String label = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "label");
                        for (String line : manager(context.getSource()).memoryDiagnostics()) {
                            net.methanium.veiled.Veiled.LOGGER.info("[MEM] {} {}", label, line);
                        }
                        CommandOutput.sendTranslated(context.getSource(), "command.veiled.maintenance.memory_recorded", label);
                    })))));
        root.then(maintenance);
    }

    private static void showCleanupStatus(CommandSourceStack source) {
        GameManager manager = manager(source);
        List<String> lines = new ArrayList<>();
        var failedStart = manager.failedStartCleanupStatus();
        if (failedStart.isPresent()) {
            var status = failedStart.get();
            lines.add("Failed-start cleanup:");
            lines.add("- match=" + status.matchId() + ", runtime=" + status.runtimeId()
                + ", failures=" + status.failures() + ", queued=" + status.queuedTicks() + " ticks"
                + ", retry-in=" + status.nextRetryTicks() + " ticks, last=" + valueOrNone(status.lastFailure()));
        } else lines.add("Failed-start cleanup: none");
        List<GameManager.AncillaryCleanupStatus> ancillary = manager.ancillaryCleanupStatuses();
        if (ancillary.isEmpty()) lines.add("Ancillary cleanup: none");
        else {
            lines.add("Ancillary cleanup (" + ancillary.size() + "):");
            for (var status : ancillary) lines.add("- match=" + status.matchId() + ", failures=" + status.failures()
                + ", pending=" + status.pendingSteps() + ", queued=" + status.queuedTicks() + " ticks"
                + ", retry-in=" + status.nextRetryTicks() + " ticks, last=" + valueOrNone(status.lastFailure()));
        }
        CommandOutput.send(source, lines);
    }

    private static String valueOrNone(String value) { return value == null ? "none" : value; }
    private static GameManager manager(CommandSourceStack source) { return ServerRuntime.get(source.getServer()); }
}
