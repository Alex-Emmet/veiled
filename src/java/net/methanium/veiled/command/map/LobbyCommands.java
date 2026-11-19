package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.runtime.*;

import com.mojang.brigadier.arguments.*;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.server.runtime.VeiledPermissions;

final class LobbyCommands {
    private LobbyCommands() {}
    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("lobby")
            .then(Commands.literal("status").executes(context -> {
                context.getSource().sendSuccess(() -> Component.literal(CommandManagers.require(context.getSource()).publicLobby().status()), false);
                return 1;
            }))
            .then(Commands.literal("go").then(Commands.argument("location", StringArgumentType.word()).executes(context ->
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
                    CommandManagers.require(source).lobbyReleaseAdministration().selectLobbyRelease(id).whenComplete((ignored, failure) -> source.getServer().execute(() -> {
                        if (failure != null) CommandRunner.reportFailure(source, "Select lobby release", failure);
                        else source.sendSuccess(() -> Component.translatable("command.veiled.lobby.selected", id), false);
                    }));
                })))));
    }
}
