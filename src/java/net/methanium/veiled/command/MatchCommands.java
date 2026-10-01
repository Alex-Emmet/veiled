package net.methanium.veiled.command;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.GameStartCheck;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledOperationException;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MatchCommands {
    private MatchCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(admin("status").executes(context -> CommandRunner.run(context, "Show status",
            () -> showGameInfo(context.getSource()))));
        root.then(admin("check").requires(CommandAvailability.capability(CommandCapability.INSPECT_START)).executes(context -> CommandRunner.run(context, "Check game", () -> {
            GameStartCheck check = manager(context.getSource()).checkStart();
            if (check.ready()) {
                var lines = new ArrayList<String>();
                lines.add("Game is ready to start with " + check.players().size() + " players.");
                check.issues().stream().filter(issue -> issue.severity() == IssueSeverity.WARNING)
                    .map(ValidationIssue::message).forEach(warning -> lines.add("Warning: " + warning));
                CommandOutput.send(context.getSource(), lines);
            } else {
                throw new VeiledOperationException(check.issues().stream()
                    .filter(issue -> issue.severity() == IssueSeverity.ERROR)
                    .map(ValidationIssue::message).toList());
            }
        })));
        root.then(admin("start").requires(CommandAvailability.capability(CommandCapability.START_MATCH))
            .executes(context -> CommandRunner.run(context, "Start game", () -> {
                manager(context.getSource()).startGame();
                CommandOutput.send(context.getSource(), "Loading the match map. Veiled will start when it is ready.");
            })));
        root.then(admin("stop").requires(CommandAvailability.capability(CommandCapability.STOP_MATCH))
            .executes(context -> CommandRunner.run(context, "Stop game", () -> {
                boolean stopped = manager(context.getSource()).stopGame();
                CommandOutput.send(context.getSource(), stopped ? "Veiled stopped." : "No Veiled game is running.");
            })));
        root.then(admin("phase").requires(CommandAvailability.capability(CommandCapability.SKIP_PHASE)).then(Commands.literal("skip")
            .executes(context -> CommandRunner.run(context, "Skip phase", () -> {
                manager(context.getSource()).skipPhase();
                CommandOutput.send(context.getSource(), "Skipped the current Veiled phase.");
            }))));
        root.then(admin("night").requires(CommandAvailability.capability(CommandCapability.INSPECT_NIGHT)).then(Commands.literal("force").requires(CommandAvailability.capability(CommandCapability.FORCE_NIGHT))
            .executes(context -> CommandRunner.run(context, "Force night progress", () -> {
                manager(context.getSource()).forceNightProgress();
                CommandOutput.send(context.getSource(), "Forced the current night input barrier to resolve.");
            }))).then(Commands.literal("status")
                .executes(context -> CommandRunner.run(context, "Show night status",
                    () -> showNightStatus(context.getSource())))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> admin(String name) {
        return Commands.literal(name).requires(VeiledPermissions::canAdminister);
    }

    private static int showGameInfo(CommandSourceStack source) {
        GameManager manager = manager(source);
        List<String> lines = new ArrayList<>();
        lines.add("State: " + manager.state());
        lines.add("Next-match participants: " + manager.waitingParticipants().size());
        lines.add("Online players: " + source.getServer().getPlayerList().getPlayers().size());
        var failedStart = manager.failedStartCleanupStatus();
        lines.add("Failed-start cleanup: " + (failedStart.isPresent() ? failedStart.get().runtimeId() : "none"));
        lines.add("Pending ancillary cleanup: " + manager.ancillaryCleanupStatuses().size());
        lines.add("Roster source: " + valueOrNone(manager.waitingConfig().roster().sourcePresetId()));
        lines.add("Public counts: " + manager.waitingConfig().roster().configuration().publicCounts());
        MapDefinition selected = manager.waitingConfig().mapId() == null ? null
            : manager.maps().get(manager.waitingConfig().mapId());
        lines.add("Map: " + (selected == null ? "none" : selected.id()));
        if (selected != null) lines.add("Map capacity: " + selected.capacity());
        GameSession session = manager.session();
        if (session != null) {
            lines.add("Phase: " + session.phase());
            lines.add("Round: " + session.round());
            lines.add("Tick: " + session.currentTick());
            lines.add("Phase ticks remaining: " + session.phaseTicksRemaining());
            lines.add("Alive players: " + session.players().stream().filter(GamePlayer::alive).count());
        }
        CommandOutput.send(source, lines);
        return 1;
    }

    private static int showNightStatus(CommandSourceStack source) {
        GameSession session = manager(source).session();
        if (session == null) {
            CommandOutput.send(source, "No Veiled game is running.");
            return 1;
        }
        List<String> lines = new ArrayList<>();
        lines.add("Night phase: " + session.phase());
        if (session.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION) {
            lines.add("Minimum time remaining: " + session.nightMinimumTicksRemaining() + " ticks");
            var blockers = session.actions().nightBlockers();
            lines.add("Players not ready: " + blockers.size());
            for (var blocker : blockers) lines.add("- " + playerName(source, blocker.playerId()) + " ["
                + (blocker.connected() ? "connected" : "disconnected") + "] required="
                + blocker.unresolvedRequired() + " optional=" + blocker.unresolvedOptional());
        }
        if (session.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION) {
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

    private static String valueOrNone(String value) {
        return value == null ? "none" : value;
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
