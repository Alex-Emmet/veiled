package net.methanium.veiled.command;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.JoinState;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

public final class CommandPolicy {
    private CommandPolicy() {}

    public static boolean allowed(CommandSourceStack source, CommandCapability capability) {
        GameManager manager = ServerRuntime.find(source.getServer());
        if (manager == null) return false;
        ServerPlayer player = source.getEntity() instanceof ServerPlayer value ? value : null;
        if (capability == CommandCapability.JOIN || capability == CommandCapability.LEAVE
                || capability == CommandCapability.AUTO) {
            if (player == null || !manager.commandCapabilities().contains(CommandCapability.CONFIGURE_WAITING)) return false;
            JoinState target = switch (capability) {
                case JOIN -> JoinState.EXPLICIT_YES;
                case LEAVE -> JoinState.EXPLICIT_NO;
                default -> JoinState.UNDECIDED;
            };
            return manager.waitingJoinState(player.getUUID()) != target;
        }
        if (!VeiledPermissions.canAdminister(source)) return false;
        var administration = manager.administrationAvailability(player == null ? null : player.getUUID());
        return switch (capability) {
            case CONFIGURE_PLAYER -> player != null && administration.waitingOperational();
            case MIGRATE_MAP_WORLD -> player != null && manager.commandCapabilities().contains(capability);
            case OPEN_EDITOR -> player != null && administration.canOpenEditor() && !manager.hasMapPreview(player.getUUID());
            case USE_EDITOR -> player != null && administration.canUseEditor();
            case CANCEL_EDITOR -> player != null && administration.canCancelEditor();
            case UNDO_EDITOR, REDO_EDITOR -> {
                var status = player == null ? null : manager.mapAdmin().status(player.getUUID());
                yield administration.canUseEditor() && status != null
                    && (capability == CommandCapability.UNDO_EDITOR ? status.canUndo() : status.canRedo());
            }
            case OPEN_PREVIEW -> player != null && administration.canOpenEditor() && !manager.hasMapPreview(player.getUUID());
            case CLOSE_PREVIEW -> player != null && manager.hasMapPreview(player.getUUID());
            default -> manager.commandCapabilities().contains(capability);
        };
    }
}
