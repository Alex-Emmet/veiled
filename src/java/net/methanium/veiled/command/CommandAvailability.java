package net.methanium.veiled.command;

import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;

final class CommandAvailability {
    private CommandAvailability() {}

    static Predicate<CommandSourceStack> capability(CommandCapability capability) {
        return source -> CommandPolicy.allowed(source, capability);
    }

}
