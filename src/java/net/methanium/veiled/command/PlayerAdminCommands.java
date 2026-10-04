package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.server.level.ServerPlayer;

final class PlayerAdminCommands {
    private PlayerAdminCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var player = Commands.literal("player").requires(CommandAccess::administrator)
            .then(Commands.literal("show")
                .then(Commands.argument("player", EntityArgument.player())
                    .executes(context -> CommandRunner.run(context, "Show player", () ->
                        showPlayerInfo(context.getSource(), EntityArgument.getPlayer(context, "player"))))));
        var voice = Commands.literal("voice");
        voice.then(Commands.literal("mute")
            .then(Commands.argument("player", EntityArgument.player())
                .executes(context -> CommandRunner.run(context, "Mute player voice", () ->
                    setMuted(context.getSource(), EntityArgument.getPlayer(context, "player"), true)))));
        voice.then(Commands.literal("unmute")
            .then(Commands.argument("player", EntityArgument.player())
                .executes(context -> CommandRunner.run(context, "Unmute player voice", () ->
                    setMuted(context.getSource(), EntityArgument.getPlayer(context, "player"), false)))));
        voice.then(Commands.literal("gain")
            .then(Commands.argument("player", EntityArgument.player())
                .then(Commands.argument("multiplier", DoubleArgumentType.doubleArg(0.0D))
                    .executes(context -> CommandRunner.run(context, "Set player voice gain", () ->
                        setVoiceGain(context.getSource(), EntityArgument.getPlayer(context, "player"),
                            DoubleArgumentType.getDouble(context, "multiplier")))))));
        voice.then(Commands.literal("gain-reset")
            .then(Commands.argument("player", EntityArgument.player())
                .executes(context -> CommandRunner.run(context, "Reset player voice gain", () ->
                    resetVoiceGain(context.getSource(), EntityArgument.getPlayer(context, "player"))))));
        voice.then(Commands.literal("show")
            .then(Commands.argument("player", EntityArgument.player())
                .executes(context -> CommandRunner.run(context, "Show player voice", () ->
                    showVoiceInfo(context.getSource(), EntityArgument.getPlayer(context, "player"))))));
        root.then(player.then(voice));
    }

    private static int setMuted(CommandSourceStack source, ServerPlayer target, boolean muted) {
        ServerRuntime.get(source.getServer()).voice().setMuted(target.getUUID(), muted);
        CommandOutput.sendTranslated(source, muted ? "command.veiled.player.voice.muted"
            : "command.veiled.player.voice.unmuted", target.getName());
        return 1;
    }

    private static int setVoiceGain(CommandSourceStack source, ServerPlayer target, double gain) {
        ServerRuntime.get(source.getServer()).voice().setAdministrativeGain(target.getUUID(), gain);
        CommandOutput.sendTranslated(source, "command.veiled.player.voice.gain", target.getName(), gain);
        return 1;
    }

    private static int resetVoiceGain(CommandSourceStack source, ServerPlayer target) {
        ServerRuntime.get(source.getServer()).voice().resetAdministrativeGain(target.getUUID());
        CommandOutput.sendTranslated(source, "command.veiled.player.voice.gain_reset", target.getName());
        return 1;
    }

    private static int showVoiceInfo(CommandSourceStack source, ServerPlayer target) {
        var lines = new ArrayList<String>();
        lines.add("Name: " + target.getName().getString());
        addVoiceInfo(lines, ServerRuntime.get(source.getServer()), target.getUUID());
        CommandOutput.send(source, lines);
        return 1;
    }

    private static void addVoiceInfo(ArrayList<String> lines, GameManager manager, UUID id) {
        var voice = manager.voice();
        lines.add("Voice muted: " + voice.muted(id));
        lines.add("Voice administrative gain: " + voice.administrativeGain(id));
        lines.add("Voice defending: " + voice.defending(id));
        lines.add("Voice effective gain: " + voice.effectiveGain(id));
    }

    private static int showPlayerInfo(CommandSourceStack source, ServerPlayer target) {
        GameManager manager = ServerRuntime.get(source.getServer());
        UUID id = target.getUUID();
        var lines = new ArrayList<String>();
        lines.add("Name: " + target.getName().getString());
        lines.add("UUID: " + id);
        lines.add("Game mode: " + target.gameMode());
        lines.add("Lobby eligible: " + manager.lobbyPlayers().contains(id));
        addVoiceInfo(lines, manager, id);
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
