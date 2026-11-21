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
import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.server.level.ServerPlayer;

public final class ParticipationCommands {
    private static final int PAGE_SIZE = 25;
    private ParticipationCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("join").requires(CommandAccess::player)
            .executes(context -> CommandRunner.run(context, "Join Veiled roster", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                afterPreference(context.getSource(), "Join Veiled roster",
                    manager(context.getSource()).connections().explicitlyJoin(player.getUUID(), player.getGameProfile().name()),
                    () -> CommandOutput.sendTranslated(context.getSource(), "command.veiled.participation.always"));
            })));
        root.then(Commands.literal("leave").requires(CommandAccess::player)
            .executes(context -> CommandRunner.run(context, "Leave Veiled roster", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                afterPreference(context.getSource(), "Leave Veiled roster",
                    manager(context.getSource()).connections().explicitlyLeave(player.getUUID(), player.getGameProfile().name()),
                    () -> CommandOutput.sendTranslated(context.getSource(), "command.veiled.participation.never"));
            })));
        root.then(Commands.literal("auto").requires(CommandAccess::player)
            .executes(context -> CommandRunner.run(context, "Reset Veiled participation", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                afterPreference(context.getSource(), "Reset Veiled participation",
                    manager(context.getSource()).connections().resetJoinState(player.getUUID(), player.getGameProfile().name()),
                    () -> CommandOutput.sendTranslated(context.getSource(), "command.veiled.participation.online"));
            })));
        root.then(Commands.literal("participants").requires(VeiledPermissions::canAdminister)
            .executes(context -> CommandRunner.run(context, "Show players", () -> showPlayers(context.getSource(), 1)))
            .then(Commands.literal("page").then(Commands.argument("page", IntegerArgumentType.integer(1))
                .executes(context -> CommandRunner.run(context, "Show players",
                    () -> showPlayers(context.getSource(), IntegerArgumentType.getInteger(context, "page"))))))
            .then(Commands.literal("history")
                .executes(context -> CommandRunner.run(context, "Show player history", () -> showHistory(context.getSource(), 1)))
                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                    .executes(context -> CommandRunner.run(context, "Show player history",
                        () -> showHistory(context.getSource(), IntegerArgumentType.getInteger(context, "page"))))))
            .then(rosterAdminCommand("include", JoinState.EXPLICIT_YES))
            .then(rosterAdminCommand("exclude", JoinState.EXPLICIT_NO))
            .then(rosterAdminCommand("auto", JoinState.UNDECIDED)));
    }

    private static void afterPreference(CommandSourceStack source, String operation, CompletableFuture<Long> completion,
            Runnable success) {
        var player = source.getPlayer();
        completion.whenComplete((ignored, failure) -> {
            if (player != null && source.getServer().getPlayerList().getPlayer(player.getUUID()) != player) return;
            if (failure == null) success.run();
            else CommandRunner.reportFailure(source, operation, failure);
        });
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
                    afterPreference(context.getSource(), "Set roster player",
                        manager.connections().setWaitingJoinState(id, name, state),
                        () -> CommandOutput.sendTranslated(context.getSource(), "command.veiled.participation.updated", name,
                            net.minecraft.network.chat.Component.translatable("command.veiled.participation.state." + state.name().toLowerCase(java.util.Locale.ROOT))));
                })));
    }

    private static CompletableFuture<Suggestions> suggestRosterPlayers(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder, JoinState target) {
        var connections = manager(context.getSource()).connections();
        var ids = java.util.stream.Stream.concat(connections.knownPlayerEntries().stream()
            .map(net.methanium.veiled.server.setup.KnownPlayerDirectory.Identity::playerId),
            connections.waitingRosterEntries().stream().map(net.methanium.veiled.server.setup.WaitingRoster.Entry::playerId));
        return CommandSuggestions.suggest(builder, ids.distinct().filter(id -> connections.participation(id) != target)
            .flatMap(id -> java.util.stream.Stream.of(connections.knownPlayerName(id), id.toString())).distinct());
    }

    private static int showPlayers(CommandSourceStack source, int page) {
        GameManager manager = manager(source);
        var players = manager.connections().waitingPlayerStatuses();
        CommandOutput.sendTranslated(source, "command.veiled.participation.heading");
        for (var player : players.stream().skip((page - 1L) * PAGE_SIZE).limit(PAGE_SIZE).toList()) {
            CommandOutput.sendTranslated(source, "command.veiled.participation.player", player.name(),
            net.minecraft.network.chat.Component.translatable("command.veiled.participation." + (player.online() ? "connected" : "offline")),
            net.minecraft.network.chat.Component.translatable("command.veiled.participation.state." + player.state().name().toLowerCase(java.util.Locale.ROOT)),
            net.minecraft.network.chat.Component.translatable("command.veiled.participation." + (player.included() ? "included" : "excluded")));
        }
        CommandOutput.sendTranslated(source, "command.veiled.participation.page", page, players.size());
        return 1;
    }

    private static int showHistory(CommandSourceStack source, int page) {
        var connections = manager(source).connections();
        var visible = connections.waitingPlayerStatuses().stream()
            .map(net.methanium.veiled.server.PlayerConnectionCoordinator.WaitingPlayerStatus::playerId)
            .collect(java.util.stream.Collectors.toSet());
        var ids = java.util.stream.Stream.concat(connections.knownPlayerEntries().stream()
            .map(net.methanium.veiled.server.setup.KnownPlayerDirectory.Identity::playerId),
            connections.waitingRosterEntries().stream().map(net.methanium.veiled.server.setup.WaitingRoster.Entry::playerId))
            .distinct().filter(id -> !visible.contains(id)).sorted(java.util.Comparator
                .comparing(connections::knownPlayerName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(java.util.Comparator.naturalOrder())).toList();
        for (UUID id : ids.stream().skip((page - 1L) * PAGE_SIZE).limit(PAGE_SIZE).toList()) {
            CommandOutput.sendTranslated(source, "command.veiled.participation.history_entry", connections.knownPlayerName(id),
                id, net.minecraft.network.chat.Component.translatable("command.veiled.participation.state."
                    + connections.participation(id).name().toLowerCase(java.util.Locale.ROOT)));
        }
        CommandOutput.sendTranslated(source, "command.veiled.participation.page", page, ids.size());
        return 1;
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
