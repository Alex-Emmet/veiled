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
        } catch (net.methanium.veiled.server.GameRuleException exception) {
            context.getSource().sendFailure(Component.translatableWithFallback(
                "error.veiled." + exception.code().toLowerCase(java.util.Locale.ROOT),
                Component.translatable("error.veiled.action_rejected").getString(), exception.arguments().toArray()));
            return 0;
        } catch (VeiledOperationException exception) {
            exception.errors().forEach(error -> context.getSource().sendFailure(Component.literal(error)));
            return 0;
        } catch (net.methanium.veiled.config.ConfigValidationException exception) {
            exception.issues().forEach(issue -> context.getSource().sendFailure(Component.translatable(issue.translationKey())));
            return 0;
        } catch (IllegalArgumentException exception) {
            String message = exception.getMessage();
            context.getSource().sendFailure(Component.literal(
                message == null || message.isBlank() ? operation + " failed." : message));
            return 0;
        } catch (RuntimeException exception) {
            Veiled.LOGGER.error("Veiled command '{}' failed", operation, exception);
            context.getSource().sendFailure(Component.translatable("command.veiled.failed"));
            return 0;
        } catch (Exception exception) {
            Veiled.LOGGER.error("Veiled command '{}' failed", operation, exception);
            context.getSource().sendFailure(Component.translatable("command.veiled.failed"));
            return 0;
        }
    }

    @FunctionalInterface
    public interface Action {
        void run() throws Exception;
    }
}
