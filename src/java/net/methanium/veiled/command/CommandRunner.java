package net.methanium.veiled.command;

import net.methanium.veiled.Veiled;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;

public final class CommandRunner {
    private CommandRunner() {}

    public static int run(CommandContext<CommandSourceStack> context, String operation, Action action) {
        try {
            // Parsed contexts may outlive the state and permissions used to build them.
            for (var node : context.getNodes()) {
                if (!node.getNode().canUse(context.getSource())) {
                    context.getSource().sendFailure(Component.literal("Command is not currently available"));
                    return 0;
                }
            }
            action.run();
            return Command.SINGLE_SUCCESS;
        } catch (Exception exception) {
            reportFailure(context.getSource(), operation, exception);
            return 0;
        }
    }

    public static void reportFailure(CommandSourceStack source, String operation, Throwable failure) {
        var projected = net.methanium.veiled.network.ActionFailureProjector.project(failure);
        source.sendFailure(Component.translatable("command.veiled.operation_failed", operation));
        source.sendFailure(Component.translatable(projected.messageKey(), projected.arguments().toArray()));
        if (projected.clientSafe()) {
            for (var issue : projected.details()) {
                source.sendFailure(Component.translatable(issue.translationKey(), issue.arguments().toArray()));
                if (!issue.path().isBlank()) source.sendFailure(Component.literal(issue.path()));
                if (issue.location() != null) source.sendFailure(Component.translatable("hud.veiled.notification.location",
                    issue.location().x(), issue.location().y(), issue.location().z()));
            }
        } else {
            Veiled.LOGGER.error("Veiled command '{}' failed", operation, failure);
        }
    }

    @FunctionalInterface
    public interface Action {
        void run() throws Exception;
    }
}
