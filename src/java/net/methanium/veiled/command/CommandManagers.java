package net.methanium.veiled.command;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;

final class CommandManagers {
    private CommandManagers() {}

    static GameManager require(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
