package net.methanium.veiled.command.match;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.connection.JoinState;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.server.level.ServerPlayer;

public final class ParticipationCommands {
    private ParticipationCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("join").requires(CommandAccess::player)
            .executes(context -> CommandRunner.run(context, "Join Veiled roster", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                manager(context.getSource()).connections().explicitlyJoin(player.getUUID(), player.getGameProfile().name());
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.participation.always");
            })));
        root.then(Commands.literal("leave").requires(CommandAccess::player)
            .executes(context -> CommandRunner.run(context, "Leave Veiled roster", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                manager(context.getSource()).connections().explicitlyLeave(player.getUUID(), player.getGameProfile().name());
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.participation.never");
            })));
        root.then(Commands.literal("auto").requires(CommandAccess::player)
            .executes(context -> CommandRunner.run(context, "Reset Veiled participation", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                manager(context.getSource()).connections().resetJoinState(player.getUUID(), player.getGameProfile().name());
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.participation.online");
            })));
        root.then(Commands.literal("participants").requires(VeiledPermissions::canAdminister)
            .executes(context -> CommandRunner.run(context, "Show players", () -> showPlayers(context.getSource())))
            .then(rosterAdminCommand("include", JoinState.EXPLICIT_YES))
            .then(rosterAdminCommand("exclude", JoinState.EXPLICIT_NO))
            .then(rosterAdminCommand("auto", JoinState.UNDECIDED)));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> rosterAdminCommand(
            String literal, JoinState state) {
        return Commands.literal(literal).requires(CommandAccess::administrator)
            .then(Commands.argument("player", StringArgumentType.word())
                .suggests((context, builder) -> suggestRosterPlayers(context, builder, state))
                .executes(context -> CommandRunner.run(context, "Set roster player", () -> {
                    GameManager manager = manager(context.getSource());
                    UUID id = manager.connections().resolveKnownPlayer(StringArgumentType.getString(context, "player"));
                    String name = manager.connections().knownPlayerName(id);
                    manager.connections().setWaitingJoinState(id, name, state);
                    CommandOutput.sendTranslated(context.getSource(), "command.veiled.participation.updated", name,
                        net.minecraft.network.chat.Component.translatable("command.veiled.participation.state." + state.name().toLowerCase(java.util.Locale.ROOT)));
                })));
    }

    private static CompletableFuture<Suggestions> suggestRosterPlayers(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder, JoinState target) {
        return CommandSuggestions.suggest(builder, manager(context.getSource()).connections().waitingPlayerStatuses().stream()
            .filter(status -> status.state() != target)
            .flatMap(status -> java.util.stream.Stream.of(status.name(), status.playerId().toString())));
    }

    private static int showPlayers(CommandSourceStack source) {
        GameManager manager = manager(source);
        var players = manager.connections().waitingPlayerStatuses();
        CommandOutput.sendTranslated(source, "command.veiled.participation.heading");
        for (var player : players) CommandOutput.sendTranslated(source, "command.veiled.participation.player", player.name(),
            net.minecraft.network.chat.Component.translatable("command.veiled.participation." + (player.online() ? "connected" : "offline")),
            net.minecraft.network.chat.Component.translatable("command.veiled.participation.state." + player.state().name().toLowerCase(java.util.Locale.ROOT)),
            net.minecraft.network.chat.Component.translatable("command.veiled.participation." + (player.included() ? "included" : "excluded")));
        if (players.isEmpty()) CommandOutput.sendTranslated(source, "command.veiled.none");
        return 1;
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
