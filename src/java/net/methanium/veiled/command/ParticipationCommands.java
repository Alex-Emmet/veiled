package net.methanium.veiled.command;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.JoinState;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.server.level.ServerPlayer;

final class ParticipationCommands {
    private ParticipationCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("join").requires(CommandAvailability.capability(CommandCapability.JOIN))
            .executes(context -> CommandRunner.run(context, "Join Veiled roster", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                manager(context.getSource()).explicitlyJoin(player.getUUID(), player.getGameProfile().name());
                CommandOutput.send(context.getSource(), "You will join the next Veiled match even if you are offline.");
            })));
        root.then(Commands.literal("leave").requires(CommandAvailability.capability(CommandCapability.LEAVE))
            .executes(context -> CommandRunner.run(context, "Leave Veiled roster", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                manager(context.getSource()).explicitlyLeave(player.getUUID(), player.getGameProfile().name());
                CommandOutput.send(context.getSource(), "You will not join Veiled matches until you change your participation state.");
            })));
        root.then(Commands.literal("auto").requires(CommandAvailability.capability(CommandCapability.AUTO))
            .executes(context -> CommandRunner.run(context, "Reset Veiled participation", () -> {
                ServerPlayer player = context.getSource().getPlayerOrException();
                manager(context.getSource()).resetJoinState(player.getUUID(), player.getGameProfile().name());
                CommandOutput.send(context.getSource(), "Veiled participation now follows whether you are online when the match starts.");
            })));
        root.then(Commands.literal("participants").requires(VeiledPermissions::canAdminister)
            .executes(context -> CommandRunner.run(context, "Show players", () -> showPlayers(context.getSource())))
            .then(rosterAdminCommand("include", JoinState.EXPLICIT_YES))
            .then(rosterAdminCommand("exclude", JoinState.EXPLICIT_NO))
            .then(rosterAdminCommand("auto", JoinState.UNDECIDED)));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> rosterAdminCommand(
            String literal, JoinState state) {
        return Commands.literal(literal).requires(CommandAvailability.capability(CommandCapability.CONFIGURE_WAITING))
            .then(Commands.argument("player", StringArgumentType.word())
                .suggests((context, builder) -> suggestRosterPlayers(context, builder, state))
                .executes(context -> CommandRunner.run(context, "Set roster player", () -> {
                    GameManager manager = manager(context.getSource());
                    UUID id = manager.resolveKnownPlayer(StringArgumentType.getString(context, "player"));
                    String name = manager.knownPlayerName(id);
                    manager.setWaitingJoinState(id, name, state);
                    CommandOutput.send(context.getSource(), "Set " + name + " participation to " + state + ".");
                })));
    }

    private static CompletableFuture<Suggestions> suggestRosterPlayers(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder, JoinState target) {
        return CommandSuggestions.suggest(builder, manager(context.getSource()).waitingPlayerStatuses().stream()
            .filter(status -> status.state() != target)
            .flatMap(status -> java.util.stream.Stream.of(status.name(), status.playerId().toString())));
    }

    private static int showPlayers(CommandSourceStack source) {
        GameManager manager = manager(source);
        var players = manager.waitingPlayerStatuses();
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add("Next match participation:");
        for (var player : players) lines.add("- " + player.name() + " ["
            + (player.online() ? "online" : "offline") + "] [" + player.state() + "] ["
            + (player.included() ? "included" : "excluded") + "]");
        if (players.isEmpty()) lines.add("- none");
        CommandOutput.send(source, lines);
        return 1;
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
