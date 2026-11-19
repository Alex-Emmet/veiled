package net.methanium.veiled.game.knowledge.information.registration;

import net.methanium.veiled.game.session.state.*;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;

public final class RegistrationEffectService {
    private final GameSession session;

    public RegistrationEffectService(GameSession session) { this.session = session; }

    public Optional<AppliedRegistrationOverride> override(UUID subject, RegistrationPurpose purpose) {
        // Higher priority wins, then lower source seat, then the newest fact from that source.
        return session.ledger().timeline().stream()
            .filter(fact -> fact.value() instanceof AppliedRegistrationOverride)
            .filter(fact -> {
                var effect = (AppliedRegistrationOverride) fact.value();
                return effect.subject().equals(subject) && effect.purpose() == purpose
                    && effect.fromRound() <= session.round() && session.round() <= effect.throughRound()
                    && (effect.ownerRoleGeneration() == null
                        || session.player(effect.source()).roleGeneration() == effect.ownerRoleGeneration());
            }).max(Comparator.<net.methanium.veiled.game.history.RecordedFact<?>>comparingInt(fact ->
                    ((AppliedRegistrationOverride) fact.value()).precedence())
                .thenComparingInt(fact -> -session.player(((AppliedRegistrationOverride) fact.value()).source()).seatIndex())
                .thenComparingLong(fact -> fact.id()))
            .map(fact -> (AppliedRegistrationOverride) fact.value());
    }
}
