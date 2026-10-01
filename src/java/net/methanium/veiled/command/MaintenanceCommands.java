package net.methanium.veiled.command;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MaintenanceCommands {
    private MaintenanceCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var maintenance = Commands.literal("maintenance").requires(CommandAccess::administrator);
        maintenance.then(CleanupCommands.tree());
        root.then(maintenance);
    }
}
