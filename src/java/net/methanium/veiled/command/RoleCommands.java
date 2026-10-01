package net.methanium.veiled.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class RoleCommands {
    private RoleCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var role = Commands.literal("role").requires(CommandAccess::administrator);
        role.then(Commands.literal("list").executes(context -> {
            CommandOutput.send(context.getSource(), RoleRegistry.all().stream()
                .map(RoleDefinition::id).sorted().toList());
            return 1;
        }));
        role.then(Commands.literal("show")
            .then(Commands.argument("role", StringArgumentType.word())
                .suggests((context, builder) -> CommandSuggestions.suggest(builder,
                    RoleRegistry.all().stream().map(RoleDefinition::id)))
                .executes(context -> CommandRunner.run(context, "Show role", () -> {
                    var definition = RoleRegistry.get(StringArgumentType.getString(context, "role"));
                    CommandOutput.send(context.getSource(), "Role: " + definition.id());
                    CommandOutput.send(context.getSource(), "Archetype: " + definition.archetype());
                    CommandOutput.send(context.getSource(), "Team: " + definition.team());
                    CommandOutput.send(context.getSource(), "Abilities: " + definition.abilityIds());
                    CommandOutput.send(context.getSource(), "Name text: " + definition.nameTranslationKey());
                    CommandOutput.send(context.getSource(), "Ability text: " + definition.abilityTranslationKey());
                }))));
        root.then(role);
    }
}
