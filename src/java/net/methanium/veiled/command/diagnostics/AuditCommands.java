package net.methanium.veiled.command.diagnostics;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.runtime.*;

import java.nio.file.Path;
import java.util.List;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.IntegerArgumentType;

public final class AuditCommands {
    private AuditCommands() {}

    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("audit").requires(CommandAccess::administrator)
            .then(Commands.literal("tail").executes(context -> tail(context, 30))
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 500))
                    .executes(context -> tail(context, IntegerArgumentType.getInteger(context, "count")))))
            .then(Commands.literal("save").executes(context -> CommandRunner.run(context, "Save audit", () -> {
                GameManager manager = manager(context.getSource());
                if (manager.session() == null) throw VeiledOperationException.translated("error.veiled.no_active_game");
                ((net.methanium.veiled.debug.MatchAuditStore) manager.session().auditStore()).save(Path.of("logs", "veiled", manager.session().matchId() + "-"
                    + Long.toUnsignedString(manager.session().seed()) + ".jsonl"), manager.session().auditEntries());
                CommandOutput.sendTranslated(context.getSource(), "command.veiled.audit.saved");
            }))));
    }

    private static int tail(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context, int count) {
        List<net.methanium.veiled.debug.AuditEntry> entries = manager(context.getSource()).matchAdministration().auditEntries();
        int start = Math.max(0, entries.size() - count);
        for (int index = start; index < entries.size(); index++) {
            CommandOutput.send(context.getSource(), entries.get(index).toString());
        }
        return entries.size() - start;
    }

    private static GameManager manager(CommandSourceStack source) {
        return ServerRuntime.get(source.getServer());
    }
}
