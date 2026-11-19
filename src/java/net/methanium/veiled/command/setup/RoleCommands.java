package net.methanium.veiled.command.setup;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.runtime.*;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public final class RoleCommands {
    private RoleCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var role = Commands.literal("role");
        role.then(Commands.literal("list").requires(CommandAccess::administrator).executes(context -> {
            CommandOutput.send(context.getSource(), RoleRegistry.all().stream()
                .map(RoleDefinition::id).sorted().toList());
            return 1;
        }));
        role.then(Commands.literal("show").requires(CommandAccess::administrator)
            .then(Commands.argument("role", StringArgumentType.word())
                .suggests((context, builder) -> CommandSuggestions.suggest(builder,
                    RoleRegistry.all().stream().map(RoleDefinition::id)))
                .executes(context -> CommandRunner.run(context, "Show role", () -> {
                    String id = StringArgumentType.getString(context, "role");
                    var definition = RoleRegistry.find(id).orElseThrow(() ->
                        net.methanium.veiled.server.runtime.VeiledOperationException.translated("error.veiled.role.unknown", id));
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
        var next = Commands.literal("next").requires(net.methanium.veiled.server.admin.AdminAuthority::mayManageNextAssignments);
        role.then(Commands.literal("set").requires(CommandAccess::canSetRole)
            .then(Commands.argument("player", StringArgumentType.word())
                .then(Commands.argument("role", StringArgumentType.word())
                    .suggests((context, builder) -> {
                        var session = net.methanium.veiled.server.ServerRuntime.get(context.getSource().getServer()).session();
                        if (session != null) session.possibleRoleIds().stream().filter(session::supportsRoleAcquisition).sorted().forEach(builder::suggest);
                        return builder.buildFuture();
                    })
                    .executes(context -> setRole(context, net.methanium.veiled.game.participant.admin.TeamPolicy.ROLE_DEFAULT))
                    .then(Commands.literal("keep-team").executes(context -> setRole(context,
                        net.methanium.veiled.game.participant.admin.TeamPolicy.KEEP_EFFECTIVE))))));
        next.then(Commands.literal("set").requires(CommandAccess::canEditNextAssignments)
            .then(Commands.argument("player", StringArgumentType.word())
                .then(Commands.argument("role", StringArgumentType.word())
                    .suggests((context, builder) -> CommandSuggestions.suggest(builder,
                        net.methanium.veiled.server.ServerRuntime.get(context.getSource().getServer()).configuration().configuredRoleIds().stream()))
                    .executes(context -> AdminCommandRunner.runAdmin(context, "Reserve next role", () -> {
                        var manager = net.methanium.veiled.server.ServerRuntime.get(context.getSource().getServer());
                        return manager.nextMatchRoles().setNextRoleAssignment(AdminParticipantResolver.resolveKnown(context.getSource(), StringArgumentType.getString(context, "player")),
                            StringArgumentType.getString(context, "role"));
                    })))));
        next.then(Commands.literal("clear").requires(CommandAccess::canEditNextAssignments)
            .then(Commands.argument("player", StringArgumentType.word())
                .executes(context -> AdminCommandRunner.runAdmin(context, "Clear next role", () -> {
                    var manager = net.methanium.veiled.server.ServerRuntime.get(context.getSource().getServer());
                    return manager.nextMatchRoles().clearNextRoleAssignment(AdminParticipantResolver.resolveKnown(context.getSource(), StringArgumentType.getString(context, "player")));
                }))));
        next.then(Commands.literal("list").executes(context -> CommandRunner.run(context, "List next roles", () -> {
            var manager = net.methanium.veiled.server.ServerRuntime.get(context.getSource().getServer());
            CommandOutput.sendTranslated(context.getSource(), "command.veiled.admin.reservations_session");
            manager.nextMatchRoles().nextRoleAssignmentsSnapshot().roleIds().entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
                .forEach(entry -> CommandOutput.sendTranslated(context.getSource(), "command.veiled.admin.reservation",
                    manager.connections().knownPlayerName(entry.getKey()), entry.getKey(), entry.getValue()));
        })));
        next.then(Commands.literal("validate").executes(context -> CommandRunner.run(context, "Validate next roles", () -> {
            var issues = net.methanium.veiled.server.ServerRuntime.get(context.getSource().getServer()).nextMatchRoles().validateNextRoleAssignments();
            if (issues.isEmpty()) CommandOutput.sendTranslated(context.getSource(), "command.veiled.admin.reservations_valid");
            else issues.forEach(issue -> context.getSource().sendFailure(net.minecraft.network.chat.Component.translatable(
                issue.translationKey(), issue.arguments().toArray())));
        })));
        role.then(next);
        root.then(role);
    }

    private static int setRole(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context,
            net.methanium.veiled.game.participant.admin.TeamPolicy policy) {
        return AdminCommandRunner.runAdmin(context, "Set current role", () -> {
            var manager = net.methanium.veiled.server.ServerRuntime.get(context.getSource().getServer());
            var session = manager.session();
            if (session == null) throw new net.methanium.veiled.game.session.error.GameRuleException("NO_ACTIVE_GAME");
            return manager.matchAdministration().setPlayerRole(AdminParticipantResolver.resolve(session, StringArgumentType.getString(context, "player")),
                StringArgumentType.getString(context, "role"), policy, AdminCommandRunner.actor(context.getSource()), "command");
        });
    }
}
