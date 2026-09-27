package net.methanium.veiled.command;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;

public final class VeiledCommands {
    private VeiledCommands() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            var root = Commands.literal("veiled");

            ParticipationCommands.register(root);
            MatchCommands.register(root);
            PlayerAdminCommands.register(root);
            PresetCommands.register(root);
            RoleCommands.register(root);
            RosterCommands.register(root);
            MapCommands.register(root);
            ConfigCommands.register(root);
            AuditCommands.register(root);
            CleanupCommands.register(root);

            dispatcher.register(root);
        });
    }
}
