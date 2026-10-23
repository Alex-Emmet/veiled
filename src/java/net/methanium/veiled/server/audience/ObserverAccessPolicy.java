package net.methanium.veiled.server.audience;

import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.server.VeiledOperationException;

public final class ObserverAccessPolicy {
    private ObserverAccessPolicy() {}

    public static void validate(GameSession session, UUID player, ObserverMode mode, boolean administrator) {
        if (session == null || session.finished())
            throw VeiledOperationException.translated("error.veiled.observe.no_match");
        if (session.findPlayer(player) != null)
            throw VeiledOperationException.translated("error.veiled.observe.participant");
        if (mode == ObserverMode.ADMIN && !administrator)
            throw VeiledOperationException.translated("error.veiled.observe.permission");
    }
}
