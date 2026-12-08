package net.methanium.veiled.game.mechanics.meeting;

import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationPurpose;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

@FunctionalInterface
public interface VoteObservationRule {
    Optional<RegistrationQuery> atLock(GameSession session, GamePlayer nominee, GamePlayer voter);

    record RegistrationQuery(UUID observer, RegistrationPurpose purpose, String source) {}
}
