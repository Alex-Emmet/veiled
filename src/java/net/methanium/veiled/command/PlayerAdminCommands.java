package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.server.level.ServerPlayer;

final class PlayerAdminCommands {
    private PlayerAdminCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("player").requires(CommandAccess::administrator)
            .then(Commands.literal("show")
                .then(Commands.argument("player", EntityArgument.player())
                    .executes(context -> CommandRunner.run(context, "Show player", () ->
                        showPlayerInfo(context.getSource(), EntityArgument.getPlayer(context, "player")))))));
    }

    private static int showPlayerInfo(CommandSourceStack source, ServerPlayer target) {
        GameManager manager = ServerRuntime.get(source.getServer());
        UUID id = target.getUUID();
        var lines = new ArrayList<String>();
        lines.add("Name: " + target.getName().getString());
        lines.add("UUID: " + id);
        lines.add("Game mode: " + target.gameMode());
        lines.add("Lobby eligible: " + manager.lobbyPlayers().contains(id));
        GameSession session = manager.session();
        if (session != null && session.findPlayer(id) != null) {
            var player = session.findPlayer(id);
            lines.add("Connected: " + player.connected());
            lines.add("Alive: " + player.alive());
            lines.add("Seat: " + player.seatIndex());
            lines.add("Role: " + (player.role() == null ? "none" : player.role().definition().id()));
        }
        CommandOutput.send(source, lines);
        return 1;
    }
}
