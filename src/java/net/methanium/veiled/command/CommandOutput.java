package net.methanium.veiled.command;

import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

public final class CommandOutput {
    private CommandOutput() {}

    public static void send(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
    }

    public static void send(CommandSourceStack source, Component message) {
        source.sendSuccess(() -> message, false);
    }

    public static void sendTranslated(CommandSourceStack source, String key, Object... arguments) {
        send(source, Component.translatable(key, arguments));
    }

    public static void send(CommandSourceStack source, List<String> lines) {
        send(source, String.join("\n", lines));
    }

    public static void fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
    }
}
