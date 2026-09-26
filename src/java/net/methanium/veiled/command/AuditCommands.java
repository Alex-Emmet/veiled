package net.methanium.veiled.command;

import java.nio.file.Path;
import java.util.List;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledOperationException;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.arguments.IntegerArgumentType;

final class AuditCommands {
    private AuditCommands() {}

    static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("audit").requires(VeiledPermissions::canAdminister)
            .then(Commands.literal("tail").executes(context -> tail(context, 30))
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 500))
                    .executes(context -> tail(context, IntegerArgumentType.getInteger(context, "count")))))
            .then(Commands.literal("save").executes(context -> CommandRunner.run(context, "Save audit", () -> {
                GameManager manager = manager(context.getSource());
                if (manager.session() == null) throw new VeiledOperationException("No active game.");
                manager.session().saveAudit(Path.of("logs", "veiled", manager.session().matchId() + "-"
                    + Long.toUnsignedString(manager.session().seed()) + ".jsonl"));
                CommandOutput.send(context.getSource(), "Audit saved.");
            }))));
    }

    private static int tail(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context, int count) {
        List<net.methanium.veiled.debug.AuditEntry> entries = manager(context.getSource()).auditEntries();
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
