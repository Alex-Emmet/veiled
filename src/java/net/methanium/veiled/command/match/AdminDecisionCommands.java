package net.methanium.veiled.command.match;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.runtime.*;

import java.util.UUID;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class AdminDecisionCommands {
    private AdminDecisionCommands() {}
    static void register(LiteralArgumentBuilder<CommandSourceStack> match) {
        var decision = Commands.literal("decision").requires(CommandAccess::administrator);
        decision.then(Commands.literal("pending").executes(context -> pending(context, false))
            .then(player().executes(context -> pending(context, true))));
        decision.then(Commands.literal("choose").requires(CommandAccess::canMutateMatch)
            .then(player().then(token()
                .then(Commands.argument("target", StringArgumentType.greedyString())
                    .executes(context -> change(context, false))))));
        decision.then(Commands.literal("recover").requires(CommandAccess::canMutateMatch)
            .then(player().then(token()
                .executes(context -> change(context, true)))));
        match.then(decision);
    }
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> player() {
        return Commands.argument("player", StringArgumentType.word()).suggests((context, builder) -> {
            var session = ServerRuntime.get(context.getSource().getServer()).session();
            if (session != null) session.players().forEach(player -> {
                builder.suggest(session.playerName(player.id()));
                builder.suggest(player.id().toString());
            });
            return builder.buildFuture();
        });
    }
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> token() {
        return Commands.argument("token", StringArgumentType.word()).suggests((context, builder) -> {
            if (!CommandAccess.canMutateMatch(context.getSource())) return builder.buildFuture();
            var session = ServerRuntime.get(context.getSource().getServer()).session();
            try {
                UUID owner = AdminParticipantResolver.resolve(session, StringArgumentType.getString(context, "player"));
                session.adminDecisions().pending(owner).forEach(pending -> builder.suggest(pending.token().toString()));
            } catch (GameRuleException invalidOwner) { }
            return builder.buildFuture();
        });
    }
    private static int pending(CommandContext<CommandSourceStack> context, boolean filtered) {
        return CommandRunner.run(context, "Inspect missing decisions", () -> {
            var session = ServerRuntime.get(context.getSource().getServer()).session();
            if (session == null) throw new GameRuleException("NO_ACTIVE_GAME");
            UUID owner = filtered ? AdminParticipantResolver.resolve(session, StringArgumentType.getString(context, "player")) : null;
            var entries = session.adminDecisions().pending(owner);
            if (entries.isEmpty()) CommandOutput.sendTranslated(context.getSource(), "command.veiled.admin.no_missing_decisions");
            for (var entry : entries) CommandOutput.sendTranslated(context.getSource(), "command.veiled.admin.pending",
                session.playerName(entry.descriptor().reference().owner()), entry.descriptor().abilityId(), entry.token(), entry.descriptor().targetSpec().kind());
        });
    }
    private static int change(CommandContext<CommandSourceStack> context, boolean recover) {
        return AdminCommandRunner.runAdmin(context, "Fill missing decision", () -> {
            var manager = ServerRuntime.get(context.getSource().getServer());
            var session = manager.session();
            if (session == null) throw new GameRuleException("NO_ACTIVE_GAME");
            UUID owner = AdminParticipantResolver.resolve(session, StringArgumentType.getString(context, "player"));
            UUID token;
            try { token = UUID.fromString(StringArgumentType.getString(context, "token")); }
            catch (IllegalArgumentException invalid) { throw new GameRuleException("STALE_ADMIN_DECISION"); }
            var actor = AdminCommandRunner.actor(context.getSource());
            if (recover) return manager.matchAdministration().recoverAdminDecision(actor, owner, token);
            return manager.matchAdministration().chooseAdminDecision(actor, owner, token, () -> AdminTargetParser.parse(
                session.adminDecisions().describe(owner, token).targetSpec().kind(),
                StringArgumentType.getString(context, "target"), value -> AdminParticipantResolver.resolve(session, value)));
        });
    }
}
