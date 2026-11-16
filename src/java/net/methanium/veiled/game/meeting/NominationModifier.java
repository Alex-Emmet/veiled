package net.methanium.veiled.game.meeting;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

@FunctionalInterface
public interface NominationModifier {
    record Context(GameSession session, GamePlayer nominator, GamePlayer nominee, long nominationId) {}
    int additionalRequiredYes(Context context);
}
