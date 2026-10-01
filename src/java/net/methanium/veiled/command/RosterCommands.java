package net.methanium.veiled.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class RosterCommands {
    private RosterCommands() {}
    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("roster").requires(VeiledPermissions::canAdminister)
            .then(Commands.literal("show").executes(context -> {
                var gameManager = manager(context.getSource());
                CommandOutput.send(context.getSource(), "Next match roster configuration");
                var roster = gameManager.waitingConfig().roster();
                var configuration = roster.configuration();
                CommandOutput.send(context.getSource(), "Source: " + (roster.sourcePresetId() == null
                    ? "custom" : "preset " + roster.sourcePresetId()));
                int players = gameManager.waitingParticipants().size();
                CommandOutput.send(context.getSource(), "Players: " + players + " (configured slots: "
                    + configuration.publicCounts().total() + ")");
                CommandOutput.send(context.getSource(), "Counts: " + configuration.publicCounts());
                CommandOutput.send(context.getSource(), "Possible roles: " + configuration.possibleRoleIds().stream().sorted().toList());
                return 1;
            }))
            .then(Commands.literal("counts").requires(CommandAvailability.capability(CommandCapability.CONFIGURE_WAITING))
                .then(Commands.argument("villagers", IntegerArgumentType.integer(0))
                    .then(Commands.argument("burdeners", IntegerArgumentType.integer(0))
                        .then(Commands.argument("accomplices", IntegerArgumentType.integer(0))
                            .then(Commands.argument("instigators", IntegerArgumentType.integer(0))
                                .executes(context -> CommandRunner.run(context, "Set roster counts", () -> {
                                    manager(context.getSource()).setRosterCounts(new RosterCounts(
                                        IntegerArgumentType.getInteger(context, "villagers"),
                                        IntegerArgumentType.getInteger(context, "burdeners"),
                                        IntegerArgumentType.getInteger(context, "accomplices"),
                                        IntegerArgumentType.getInteger(context, "instigators")));
                                    CommandOutput.send(context.getSource(), "Updated configured roster counts.");
                                }))))))));
    }
    private static GameManager manager(CommandSourceStack source) { return ServerRuntime.get(source.getServer()); }
}
