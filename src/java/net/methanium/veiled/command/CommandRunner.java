package net.methanium.veiled.command;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.VeiledOperationException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;

public final class CommandRunner {
    private CommandRunner() {}

    public static int run(CommandContext<CommandSourceStack> context, String operation, Action action) {
        try {
            action.run();
            return Command.SINGLE_SUCCESS;
        } catch (Exception exception) {
            reportFailure(context.getSource(), operation, exception);
            return 0;
        }
    }

    public static void reportFailure(CommandSourceStack source, String operation, Throwable failure) {
        Throwable cause = unwrap(failure);
        if (cause instanceof net.methanium.veiled.server.GameRuleException exception) {
            source.sendFailure(Component.translatableWithFallback(
                "error.veiled." + exception.code().toLowerCase(java.util.Locale.ROOT),
                Component.translatable("error.veiled.action_rejected").getString(), exception.arguments().toArray()));
            return;
        }
        if (cause instanceof VeiledOperationException exception) {
            exception.messages().forEach(source::sendFailure);
            return;
        }
        if (cause instanceof net.methanium.veiled.config.ConfigValidationException exception) {
            exception.issues().forEach(issue -> source.sendFailure(Component.translatable(
                issue.translationKey(), issue.arguments().toArray())));
            return;
        }
        if (cause instanceof IllegalArgumentException exception) {
            Veiled.LOGGER.warn("Veiled command '{}' rejected an invalid argument", operation, exception);
            source.sendFailure(Component.translatable("command.veiled.invalid_argument"));
            return;
        }
        Veiled.LOGGER.error("Veiled command '{}' failed", operation, cause);
        source.sendFailure(Component.translatable("command.veiled.failed"));
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    @FunctionalInterface
    public interface Action {
        void run() throws Exception;
    }
}
