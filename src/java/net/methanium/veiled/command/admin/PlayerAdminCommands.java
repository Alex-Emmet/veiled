package net.methanium.veiled.command.admin;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.command.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;

import java.util.ArrayList;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.server.level.ServerPlayer;

public final class PlayerAdminCommands {
    private PlayerAdminCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var player = Commands.literal("player").requires(CommandAccess::administrator)
            .then(Commands.literal("show")
                 .then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                     .executes(context -> CommandRunner.run(context, "Show player", () ->
                         showPlayerInfo(context.getSource(), com.mojang.brigadier.arguments.StringArgumentType.getString(context, "player"))))));
        player.then(Commands.literal("resync").then(Commands.argument("player", EntityArgument.player())
            .executes(context -> AdminCommandRunner.runAdmin(context, "Resynchronize player", () -> {
                var manager = ServerRuntime.get(context.getSource().getServer());
                try {
                    manager.connections().resynchronize(EntityArgument.getPlayer(context, "player").getUUID());
                } catch (com.mojang.brigadier.exceptions.CommandSyntaxException unavailable) {
                    return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
                        net.methanium.veiled.game.participant.admin.AdminResult.Code.UNAVAILABLE, "recipient_offline");
                }
                return net.methanium.veiled.game.participant.admin.AdminResult.applied("views_resynchronized");
            }))));
        player.then(Commands.literal("return").requires(CommandAccess::canReturnPlayer).then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
            .executes(context -> AdminCommandRunner.runAdmin(context, "Return player", () -> {
                var manager = ServerRuntime.get(context.getSource().getServer());
                var session = manager.session();
                if (session == null) throw new net.methanium.veiled.game.session.error.GameRuleException("NO_ACTIVE_GAME");
                return manager.matchAdministration().returnPlayer(AdminParticipantResolver.resolve(session,
                    com.mojang.brigadier.arguments.StringArgumentType.getString(context, "player")));
            }))));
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
        var lines = new ArrayList<net.minecraft.network.chat.Component>();
        lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.info.name", target.getName()));
        addVoiceInfo(lines, ServerRuntime.get(source.getServer()), target.getUUID());
        CommandOutput.sendLines(source, lines);
        return 1;
    }

    private static void addVoiceInfo(ArrayList<net.minecraft.network.chat.Component> lines, GameManager manager, UUID id) {
        var voice = manager.voice();
        lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.voice.muted_state", voice.muted(id)));
        lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.voice.admin_gain", voice.administrativeGain(id)));
        lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.voice.defending", voice.defending(id)));
        lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.voice.effective_gain", voice.effectiveGain(id)));
    }

    private static int showPlayerInfo(CommandSourceStack source, String requested) {
        GameManager manager = ServerRuntime.get(source.getServer());
        UUID id = AdminParticipantResolver.resolveKnown(source, requested);
        var target = source.getServer().getPlayerList().getPlayer(id);
        var lines = new ArrayList<net.minecraft.network.chat.Component>();
        lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.info.name",
            manager.session() != null && manager.session().findPlayer(id) != null ? manager.session().playerName(id) : manager.connections().knownPlayerName(id)));
        lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.info.uuid", id));
        lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.admin.server_online", target != null));
        if (target != null) lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.info.game_mode", target.gameMode()));
        lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.info.lobby_eligible", manager.connections().lobbyPlayers().contains(id)));
        addVoiceInfo(lines, manager, id);
        GameSession session = manager.session();
        if (session != null && session.findPlayer(id) != null) {
            var player = session.findPlayer(id);
            lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.info.connected", player.connected()));
            lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.info.alive", player.alive()));
            lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.info.seat", player.seatIndex()));
            var role = player.role() == null ? net.minecraft.network.chat.Component.translatable("command.veiled.none")
                : net.minecraft.network.chat.Component.literal(player.role().definition().id());
            lines.add(net.minecraft.network.chat.Component.translatable("command.veiled.player.info.role", role));
        }
        CommandOutput.sendLines(source, lines);
        return 1;
    }
}
