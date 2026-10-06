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
                    String id = StringArgumentType.getString(context, "role");
                    var definition = RoleRegistry.find(id).orElseThrow(() ->
                        net.methanium.veiled.server.VeiledOperationException.translated("error.veiled.role.unknown", id));
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.role.id", definition.id());
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.role.archetype",
                        net.minecraft.network.chat.Component.translatable("archetype.veiled."
                            + definition.archetype().name().toLowerCase(java.util.Locale.ROOT)));
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.role.team",
                        net.minecraft.network.chat.Component.translatable("team.veiled."
                            + definition.team().name().toLowerCase(java.util.Locale.ROOT)));
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.role.abilities", definition.abilityIds());
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.role.name_key", definition.nameTranslationKey());
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.role.ability_key", definition.abilityTranslationKey());
                }))));
        root.then(role);
    }
}
