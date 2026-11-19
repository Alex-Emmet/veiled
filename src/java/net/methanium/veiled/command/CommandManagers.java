package net.methanium.veiled.command;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;

public final class CommandManagers {
    private CommandManagers() {}

    public static GameManager require(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
