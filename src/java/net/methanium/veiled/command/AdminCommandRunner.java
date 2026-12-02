package net.methanium.veiled.command;

import java.util.Locale;
import java.util.function.Supplier;
import com.mojang.brigadier.context.CommandContext;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.participant.admin.AdminActor;
import net.methanium.veiled.game.participant.admin.AdminResult;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public final class AdminCommandRunner {
    private AdminCommandRunner() {}
    public static AdminActor actor(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player
            ? new AdminActor(player.getUUID(), player.getGameProfile().name()) : new AdminActor(null, "server");
    }
    public static int runAdmin(CommandContext<CommandSourceStack> context, String operation, Supplier<AdminResult> action) {
        var source = context.getSource();
        try {
            for (var node : context.getNodes()) {
                if (!node.getNode().canUse(source)) {
                    source.sendFailure(Component.translatable("command.veiled.unavailable"));
                    return 0;
                }
            }
            var result = action.get();
            try {
                String reasonKey = switch (result.detail()) {
                    case "ALLOCATION_LOCKED" -> "allocation_locked";
                    case "RESERVED_ROLE_DISABLED" -> "disabled_role";
                    case "recovery_not_configured" -> "recovery_not_configured";
                    case "decision_accepted_resolution_failed", "ROLE_CHANGED_RESOLUTION_FAILED" -> "committed_failure";
                    case "UNSUPPORTED_ACQUISITION" -> "unsupported_acquisition";
                    default -> null;
                };
                var message = Component.translatable("command.veiled.admin." + (reasonKey == null
                    ? "result." + result.code().name().toLowerCase(Locale.ROOT) : reasonKey));
                if (result.code() == AdminResult.Code.APPLIED || result.code() == AdminResult.Code.UNCHANGED
                        || result.code() == AdminResult.Code.PENDING)
                    CommandOutput.send(source, message);
                else source.sendFailure(message);
            } catch (RuntimeException failure) {
                Veiled.LOGGER.warn("Admin command '{}' completed with {}; feedback failed", operation, result.code(), failure);
            }
            return result.changed() ? 1 : 0;
        } catch (Exception failure) {
            CommandRunner.reportFailure(source, operation, failure);
            var manager = net.methanium.veiled.server.ServerRuntime.find(source.getServer());
            if (manager != null && manager.matchFaulted())
                source.sendFailure(Component.translatable("command.veiled.admin.failure_state"));
            return 0;
        }
    }
}
