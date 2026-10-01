package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class CleanupCommands {
    private CleanupCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(tree());
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("cleanup").requires(CommandAccess::administrator)
            .then(Commands.literal("status").executes(context -> CommandRunner.run(context, "Show cleanup status",
                () -> showStatus(context.getSource()))))
            .then(Commands.literal("retry")
                .executes(context -> CommandRunner.run(context, "Retry cleanup", () -> {
                int attempted = manager(context.getSource()).retryCleanupNow();
                CommandOutput.send(context.getSource(), "Retried " + attempted + " pending cleanup operation(s).");
            })));
    }

    private static void showStatus(CommandSourceStack source) {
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

    private static String valueOrNone(String value) {
        return value == null ? "none" : value;
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
