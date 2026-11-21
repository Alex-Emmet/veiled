package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.runtime.*;

import com.mojang.brigadier.arguments.*;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.server.runtime.VeiledPermissions;

final class LobbyCommands {
    private LobbyCommands() {}
    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("lobby")
            .then(Commands.literal("status").executes(context -> {
                var source = context.getSource();
                var lobby = CommandManagers.require(source).publicLobby();
                source.sendSuccess(() -> VeiledPermissions.canAdminister(source) ? Component.literal(lobby.status())
                    : Component.translatable(lobby.lifecycleStatus().publicReasonKey()), false);
                return 1;
            }))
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
                }))))
            .then(Commands.literal("create").requires(source -> VeiledPermissions.canAdminister(source) && CommandAccess.canOpenEditor(source))
                .then(Commands.argument("map", StringArgumentType.word()).then(Commands.argument("radius", DoubleArgumentType.doubleArg(1, 1024))
                    .executes(context -> CommandRunner.run(context, "Create lobby workspace", () ->
                        CommandManagers.require(context.getSource()).lobbyReleaseAdministration().createLobbyEditor(context.getSource().getPlayerOrException(),
                            StringArgumentType.getString(context, "map"), DoubleArgumentType.getDouble(context, "radius")))))))
            .then(Commands.literal("seal").requires(VeiledPermissions::canAdminister)
                .then(Commands.argument("map", StringArgumentType.word()).then(Commands.argument("revision", LongArgumentType.longArg(1))
                    .then(Commands.argument("release", StringArgumentType.word()).executes(context -> CommandRunner.run(context, "Seal lobby release", () -> {
                        var source = context.getSource();
                        CommandManagers.require(source).lobbyReleaseAdministration().sealLobbyRelease(StringArgumentType.getString(context, "map"),
                            LongArgumentType.getLong(context, "revision"), StringArgumentType.getString(context, "release"))
                            .whenComplete((release, failure) -> source.getServer().execute(() -> {
                                if (failure != null) CommandRunner.reportFailure(source, "Seal lobby release", failure);
                                else source.sendSuccess(() -> Component.translatable("command.veiled.lobby.sealed", release.releaseId()), false);
                            }));
                    }))))))
            .then(Commands.literal("select").requires(VeiledPermissions::canAdminister)
                .then(Commands.argument("release", StringArgumentType.word()).executes(context -> CommandRunner.run(context, "Select lobby release", () -> {
                    var source = context.getSource(); var id = StringArgumentType.getString(context, "release");
                    var manager = CommandManagers.require(source);
                    manager.lobbyReleaseAdministration().selectLobbyRelease(id).whenComplete((ignored, failure) -> source.getServer().execute(() -> {
                        if (failure != null) CommandRunner.reportFailure(source, "Select lobby release", failure);
                        else {
                            manager.publicLobby().selectOnRestart(id);
                            source.sendSuccess(() -> Component.translatable("command.veiled.lobby.selected", id), false);
                        }
                    }));
                })))));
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
        return command;
    }

}
