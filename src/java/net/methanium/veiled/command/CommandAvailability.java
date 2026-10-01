package net.methanium.veiled.command;

import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;

final class CommandAvailability {
    private CommandAvailability() {}

    static Predicate<CommandSourceStack> capability(CommandCapability capability) {
        return switch (capability) {
            case JOIN, LEAVE, AUTO -> CommandAccess::player;
            case CONFIGURE_PLAYER, OPEN_EDITOR, USE_EDITOR, CANCEL_EDITOR, UNDO_EDITOR,
                    REDO_EDITOR, OPEN_PREVIEW, CLOSE_PREVIEW -> CommandAccess::administratorPlayer;
            default -> CommandAccess::administrator;
        };
    }

}
