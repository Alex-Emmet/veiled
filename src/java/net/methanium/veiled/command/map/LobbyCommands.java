package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.runtime.*;

import com.mojang.brigadier.arguments.*;
import java.util.UUID;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload;
import net.methanium.veiled.network.view.setup.room.LobbyActionToken;
import net.methanium.veiled.network.view.setup.room.LobbyAdminAction;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.server.runtime.VeiledPermissions;

final class LobbyCommands {
    private LobbyCommands() {}
    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var lobbyRoot = Commands.literal("lobby")
            .then(Commands.literal("status").executes(context -> {
                var source = context.getSource();
                var manager = CommandManagers.require(source);
                var lobby = manager.publicLobby();
                if (VeiledPermissions.canAdminister(source)) {
                    source.sendSuccess(() -> Component.literal(lobby.status()), false);
                    var restart = manager.lobbyReleaseAdministration().nextRestart();
                    if (restart.availability() == net.methanium.veiled.network.view.setup.room.LobbyAdminView.SelectionAvailability.UNREAD) {
                        source.sendSuccess(() -> Component.translatable("lobby.veiled.selection.unavailable"), false);
                    } else {
                        var target = restart.target();
                        if (!restart.enabled()) {
                            source.sendSuccess(() -> Component.translatable("lobby.veiled.selection.disabled"), false);
                        }
                        target.ifPresent(id -> source.sendSuccess(() -> Component.translatable(
                            restart.enabled() ? "lobby.veiled.release.selected" : "lobby.veiled.selection.remembered", id), false));
                        source.sendSuccess(() -> Component.translatable("lobby.veiled.selection.stability", restart.stabilityMillis()), false);
                    }
                    restart.unresolvedOperation().ifPresent(id ->
                        source.sendFailure(Component.translatable("command.veiled.lobby.write_unresolved", id.toString())));
                } else {
                    source.sendSuccess(() -> Component.translatable(switch (lobby.availability().destination()) {
                        case FALLBACK -> "lobby.veiled.destination.fallback";
                        case UNAVAILABLE -> "lobby.veiled.destination.unavailable";
                        case RECOVERY, PUBLIC_LOBBY -> lobby.lifecycleStatus().publicReasonKey();
                    }), false);
                }
                return 1;
            }))
            .then(recovery("retry", LobbyAdminAction.RETRY_PREPARATION))
            .then(recovery("recheck", LobbyAdminAction.RECHECK_PREPARATION))
            .then(recovery("reconcile", LobbyAdminAction.RECONCILE_FINALIZATION))
            .then(tutorial())
            .then(Commands.literal("go").then(Commands.argument("location", StringArgumentType.word())
                .suggests((context, builder) -> {
                    var source = context.getSource();
                    var player = source.getPlayer();
                    var manager = net.methanium.veiled.server.ServerRuntime.find(source.getServer());
                    if (player == null || manager == null) return builder.buildFuture();
                    var runtime = manager.lobbyAccess().lobbyRuntime(player.level());
                    if (runtime == null || !runtime.contains(player)) return builder.buildFuture();
                    return SharedSuggestionProvider.suggest(runtime.release().definition().spatial().locations().stream()
                        .map(net.methanium.veiled.map.spatial.NamedLocation::id), builder);
                }).executes(context ->
                CommandRunner.run(context, "Lobby guidance", () -> {
                    var manager = CommandManagers.require(context.getSource());
                    manager.lobbyAccess().guideToLocation(context.getSource().getPlayerOrException(), StringArgumentType.getString(context, "location"));
                }))));
        LobbyReleaseCommands.register(lobbyRoot);
        root.then(lobbyRoot);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> recovery(String verb, LobbyAdminAction action) {
        return Commands.literal(verb).requires(VeiledPermissions::canAdminister)
            .executes(context -> CommandRunner.run(context, "Lobby recovery", () -> recover(context.getSource(), action, null)))
            .then(Commands.argument("target", StringArgumentType.string()).suggests((context, builder) -> {
                var assessment = CommandManagers.require(context.getSource()).roomPresence().lobbyAdministration().assess();
                var token = assessment.token();
                if (token != null && assessment.actions().contains(action)) {
                    builder.suggest("\"" + token.roomEpoch() + "," + token.installationId() + ","
                        + token.preparationGeneration() + "," + token.actionRevision() + "\"");
                }
                return builder.buildFuture();
            }).executes(context ->
                CommandRunner.run(context, "Lobby recovery", () -> recover(context.getSource(), action,
                    target(StringArgumentType.getString(context, "target"))))));
    }

    private static LobbyActionToken target(String value) {
        var parts = value.split(",", -1);
        try {
            if (parts.length != 4) throw new IllegalArgumentException();
            return new LobbyActionToken(UUID.fromString(parts[0]), UUID.fromString(parts[1]), Long.parseLong(parts[2]), Long.parseLong(parts[3]));
        } catch (IllegalArgumentException invalid) {
            throw VeiledOperationException.translated("lobby.veiled.action.stale_context");
        }
    }

    private static void recover(CommandSourceStack source, LobbyAdminAction action, LobbyActionToken expected) {
        var room = CommandManagers.require(source).roomPresence();
        var result = room.lobbyAdministration().execute(source, action, expected);
        var key = "lobby.veiled.action." + result.name().toLowerCase(java.util.Locale.ROOT);
        if (result != LobbyActionResultPayload.Status.ACCEPTED) throw VeiledOperationException.translated(key);
        var actor = source.getPlayer();
        if (actor != null) room.refreshLobbyStatus(actor);
        source.sendSuccess(() -> Component.translatable(key), false);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> tutorial() {
        var command = Commands.literal("tutorial");
        for (var action : net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload.Action.values()) {
            command.then(Commands.literal(action.name().toLowerCase(java.util.Locale.ROOT)).executes(context ->
                CommandRunner.run(context, "Tutorial", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).tutorials().run(source.getPlayerOrException(), action);
                })));
        }
        command.then(Commands.literal("retry").requires(VeiledPermissions::canAdminister)
            .then(Commands.argument("participant", net.minecraft.commands.arguments.UuidArgument.uuid())
                .executes(context -> CommandRunner.run(context, "Retry tutorial checkpoint", () -> {
                    var source = context.getSource();
                    var id = net.minecraft.commands.arguments.UuidArgument.getUuid(context, "participant");
                    CommandManagers.require(source).tutorials().retryProgress(id);
                    source.sendSuccess(() -> Component.translatable("veiled.tutorial.retry_requested"), false);
                }))));
        var reset = Commands.argument("participant", net.minecraft.commands.arguments.UuidArgument.uuid());
        for (String disposition : java.util.List.of("paused", "skipped")) {
            reset.then(Commands.literal(disposition).executes(context -> CommandRunner.run(context, "Reset tutorial checkpoint", () -> {
                var source = context.getSource();
                var id = net.minecraft.commands.arguments.UuidArgument.getUuid(context, "participant");
                CommandManagers.require(source).tutorials().resetProgress(id, disposition.equals("skipped")).thenAccept(committed -> {
                    if (committed) source.sendSuccess(() -> Component.translatable("veiled.tutorial.reset_preserved", id.toString()), false);
                    else source.sendFailure(Component.translatable("veiled.tutorial.reset_failed", id.toString()));
                });
            })));
        }
        command.then(Commands.literal("reset").requires(VeiledPermissions::canAdminister).then(reset));
        return command;
    }

}
