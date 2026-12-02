package net.methanium.veiled.game.mechanics.meeting.nomination;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

@FunctionalInterface
public interface NominationModifier {
    record Context(GameSession session, GamePlayer nominator, GamePlayer nominee, long nominationId) {}
    int additionalRequiredYes(Context context);
}
