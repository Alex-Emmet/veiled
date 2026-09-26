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
        } catch (VeiledOperationException exception) {
            exception.errors().forEach(error -> context.getSource().sendFailure(Component.literal(error)));
            return 0;
        } catch (IllegalArgumentException exception) {
            String message = exception.getMessage();
            context.getSource().sendFailure(Component.literal(
                message == null || message.isBlank() ? operation + " failed." : message));
            return 0;
        } catch (RuntimeException exception) {
            Veiled.LOGGER.error("Veiled command '{}' failed", operation, exception);
            String detail = exception.getMessage();
            context.getSource().sendFailure(Component.literal(
                detail == null || detail.isBlank() ? "Veiled command failed. See the server log."
                    : operation + " failed: " + detail));
            return 0;
        } catch (Exception exception) {
            Veiled.LOGGER.error("Veiled command '{}' failed", operation, exception);
            context.getSource().sendFailure(Component.literal(operation + " failed. See the server log."));
            return 0;
        }
    }

    @FunctionalInterface
    public interface Action {
        void run() throws Exception;
    }
}
