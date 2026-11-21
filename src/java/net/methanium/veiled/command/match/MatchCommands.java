package net.methanium.veiled.command.match;

import net.methanium.veiled.command.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.setup.*;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.setup.GameStartCheck;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public final class MatchCommands {
    private MatchCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var match = admin("match");
        match.then(Commands.literal("setup").requires(CommandAccess::canConfigureWaitingPlayer)
            .executes(context -> CommandRunner.run(context, "Open match setup", () -> {
                var source = context.getSource();
                var player = source.getPlayerOrException();
                var manager = manager(source);
                manager.setupAccess().sendSetupSnapshot(player, net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload.PUSH);
                net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                    new net.methanium.veiled.network.payload.setup.snapshot.MatchSetupPayload(manager.configuration().matchSetupView(), true));
            })));
        match.then(admin("status").executes(context -> CommandRunner.run(context, "Show status",
            () -> showGameInfo(context.getSource()))));
        match.then(admin("check").requires(CommandAccess::canCheckMatch).executes(context -> {
            if (!CommandAccess.canCheckMatch(context.getSource())) {
                context.getSource().sendFailure(net.minecraft.network.chat.Component.translatable("command.veiled.unavailable"));
                return 0;
            }
            GameStartCheck check = manager(context.getSource()).startup().checkStart();
            if (check.ready()) {
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.match.ready", check.players().size());
                check.issues().stream().filter(issue -> issue.severity() == IssueSeverity.WARNING)
                    .forEach(issue -> CommandOutput.send(context.getSource(), net.minecraft.network.chat.Component.translatable(
                        issue.translationKey(), issue.arguments().toArray())));
            } else {
                check.issues().stream()
                    .filter(issue -> issue.severity() == IssueSeverity.ERROR)
                    .forEach(issue -> context.getSource().sendFailure(net.minecraft.network.chat.Component.translatable(
                        issue.translationKey(), issue.arguments().toArray())));
                return 0;
            }
            return 1;
        }));
        match.then(admin("start").requires(CommandAccess::canStartMatch)
            .executes(context -> CommandRunner.run(context, "Start game", () -> {
                var source = context.getSource();
                manager(source).startup().startGame(source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player
                    ? player.getUUID() : null);
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.match.loading");
            })));
        match.then(admin("stop").requires(CommandAccess::canStopMatch)
            .executes(context -> CommandRunner.run(context, "Stop game", () -> {
                boolean stopped = manager(context.getSource()).shutdownCoordinator().stopGame();
                CommandOutput.sendTranslated(context.getSource(), stopped ? "command.veiled.match.stopped" : "error.veiled.no_active_game");
            })));
        match.then(admin("terminate").requires(CommandAccess::canTerminateFailedMatch)
            .executes(context -> CommandRunner.run(context, "Terminate failed match", () -> {
                boolean terminated = manager(context.getSource()).shutdownCoordinator().terminateFailedResolution();
                CommandOutput.sendTranslated(context.getSource(), terminated
                    ? "command.veiled.match.failed_resolution_terminated" : "error.veiled.match.no_failed_resolution");
            })));
        match.then(admin("phase").then(Commands.literal("skip").requires(CommandAccess::canSkipPhase)
            .executes(context -> CommandRunner.run(context, "Skip phase", () -> {
                manager(context.getSource()).matchAdministration().skipPhase();
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.match.phase_skipped");
            }))));
        var night = admin("night");
        night.then(Commands.literal("force").requires(CommandAccess::canForceNightProgress)
            .executes(context -> CommandRunner.run(context, "Force night progress", () -> {
                manager(context.getSource()).matchAdministration().forceNightProgress();
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.match.night_forced");
            })));
        night.then(Commands.literal("status")
                .executes(context -> CommandRunner.run(context, "Show night status",
                    () -> showNightStatus(context.getSource()))));
        night.then(Commands.literal("player").requires(CommandAccess::canSkipNightPlayer)
            .then(Commands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                .suggests((context, builder) -> {
                    var session = manager(context.getSource()).session();
                    if (session != null) session.players().forEach(player -> builder.suggest(session.playerName(player.id())));
                    return builder.buildFuture();
                })
                 .executes(context -> AdminCommandRunner.runAdmin(context, "Skip missing player night input", () -> {
                    var source = context.getSource();
                    var manager = manager(source);
                    var session = manager.session();
                    if (session == null) throw new IllegalArgumentException("No active match");
                    String requested = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "player");
                     return manager.matchAdministration().forceNightPlayer(AdminParticipantResolver.resolve(session, requested), AdminCommandRunner.actor(source));
                }))));
        match.then(night);
        AdminDecisionCommands.register(match);
        match.then(Commands.literal("pause").requires(CommandAccess::canPauseMatch)
            .executes(context -> AdminCommandRunner.runAdmin(context, "Pause match", () ->
                manager(context.getSource()).matchAdministration().pauseMatch(true, AdminCommandRunner.actor(context.getSource())))));
        match.then(Commands.literal("resume").requires(CommandAccess::canResumeMatch)
            .executes(context -> AdminCommandRunner.runAdmin(context, "Resume match", () ->
                manager(context.getSource()).matchAdministration().pauseMatch(false, AdminCommandRunner.actor(context.getSource())))));
        match.then(Commands.literal("time").then(Commands.literal("add").requires(CommandAccess::canExtendDiscussion)
            .then(Commands.argument("seconds", com.mojang.brigadier.arguments.LongArgumentType.longArg(1))
                .executes(context -> AdminCommandRunner.runAdmin(context, "Extend discussion", () ->
                    manager(context.getSource()).matchAdministration().addDiscussionTime(com.mojang.brigadier.arguments.LongArgumentType.getLong(context, "seconds"),
                        AdminCommandRunner.actor(context.getSource())))))));
        root.then(match);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> admin(String name) {
        return Commands.literal(name).requires(CommandAccess::administrator);
    }

    private static int showGameInfo(CommandSourceStack source) {
        GameManager manager = manager(source);
        CommandOutput.sendTranslated(source, "command.veiled.match.state", manager.state());
        manager.startup().matchPreparationProgress().ifPresent(progress -> CommandOutput.sendTranslated(source,
            "command.veiled.match.preparation", progress.stage(), progress.completed(), progress.total(),
            progress.detail()));
        CommandOutput.sendTranslated(source, "command.veiled.match.participants", manager.connections().waitingParticipants().size());
        CommandOutput.sendTranslated(source, "command.veiled.match.online", source.getServer().getPlayerList().getPlayers().size());
        var failedStart = manager.shutdownCoordinator().failedStartCleanupStatus();
        CommandOutput.sendTranslated(source, "command.veiled.match.failed_cleanup", failedStart.isPresent()
            ? failedStart.get().runtimeId() : net.minecraft.network.chat.Component.translatable("command.veiled.none"));
        CommandOutput.sendTranslated(source, "command.veiled.match.pending_cleanup", manager.shutdownCoordinator().ancillaryCleanupStatuses().size());
        CommandOutput.sendTranslated(source, "command.veiled.roster.source", manager.configuration().waitingConfig().roster().sourcePresetId() == null
            ? net.minecraft.network.chat.Component.translatable("screen.veiled.roster_setup.custom") : manager.configuration().waitingConfig().roster().sourcePresetId());
        var counts = manager.configuration().waitingConfig().roster().configuration().publicCounts();
        CommandOutput.sendTranslated(source, "command.veiled.roster.counts", counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators(), counts.neutrals());
        MapDefinition selected = manager.configuration().waitingConfig().mapId() == null ? null
            : manager.maps().get(manager.configuration().waitingConfig().mapId());
        CommandOutput.sendTranslated(source, "command.veiled.match.map", selected == null
            ? net.minecraft.network.chat.Component.translatable("command.veiled.none") : selected.id());
        if (selected != null) CommandOutput.sendTranslated(source, "command.veiled.maps.capacity", selected.capacity());
        GameSession session = manager.session();
        if (session != null) {
            CommandOutput.sendTranslated(source, "command.veiled.match.phase", session.phase());
            CommandOutput.sendTranslated(source, "command.veiled.admin.health", manager.matchFaulted(),
                session.resolution().status(), manager.matchTerminating());
            CommandOutput.sendTranslated(source, "command.veiled.admin.paused", session.paused());
            CommandOutput.sendTranslated(source, "command.veiled.match.round", session.round());
            CommandOutput.sendTranslated(source, "command.veiled.match.tick", session.currentTick());
            CommandOutput.sendTranslated(source, "command.veiled.match.remaining_ticks", session.phaseTicksRemaining());
            CommandOutput.sendTranslated(source, "command.veiled.match.alive", session.players().stream().filter(GamePlayer::alive).count());
        }
        return 1;
    }

    private static int showNightStatus(CommandSourceStack source) {
        GameSession session = manager(source).session();
        if (session == null) {
            CommandOutput.sendTranslated(source, "error.veiled.no_active_game");
            return 1;
        }
        List<String> lines = new ArrayList<>();
        lines.add("Night phase: " + session.phase());
        if (session.phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION) {
            lines.add("Minimum time remaining: " + session.nightMinimumTicksRemaining() + " ticks");
            var blockers = session.actions().nightBlockers();
            lines.add("Players not ready: " + blockers.size());
            for (var blocker : blockers) lines.add("- " + playerName(source, blocker.playerId()) + " ["
                + (blocker.connected() ? "connected" : "disconnected") + "] required="
                + blocker.unresolvedRequired() + " optional=" + blocker.unresolvedOptional());
        }
        if (session.phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION) {
            lines.add("Pending triggered prompts: " + session.prompts().pending().size());
            for (var prompt : session.prompts().pending()) {
                GamePlayer owner = session.player(prompt.player());
                var ability = session.findAbility(owner, prompt.abilityInstance());
                lines.add("- " + playerName(source, owner.id()) + " ["
                    + (owner.connected() ? "connected" : "disconnected") + "] "
                    + ability.definition().id() + " timeout=" + prompt.timeoutTick());
            }
        }
        CommandOutput.send(source, lines);
        return 1;
    }

    private static String playerName(CommandSourceStack source, java.util.UUID id) {
        var player = source.getServer().getPlayerList().getPlayer(id);
        return player == null ? id.toString() : player.getName().getString();
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
