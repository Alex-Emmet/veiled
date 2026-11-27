package net.methanium.veiled.game.knowledge.information.registration;

import net.methanium.veiled.game.session.state.*;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;

import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.session.state.GameSession;

public final class RegistrationEffectService {
    private final GameSession session;

    public RegistrationEffectService(GameSession session) { this.session = session; }

    public Optional<AppliedRegistrationOverride> override(UUID subject, RegistrationPurpose purpose) {
        // Higher priority wins, then lower source seat, then the newest fact from that source.
        return session.ledger().facts(AppliedRegistrationOverride.class).stream()
            .filter(fact -> {
                var effect = fact.value();
                return effect.subject().equals(subject) && effect.purpose() == purpose
                    && effect.fromRound() <= session.round() && session.round() <= effect.throughRound()
                    && (effect.ownerRoleGeneration() == null
                        || session.player(effect.source()).roleGeneration() == effect.ownerRoleGeneration());
            }).max(Comparator.<RecordedFact<AppliedRegistrationOverride>>comparingInt(fact -> fact.value().precedence())
                .thenComparingInt(fact -> -session.player(fact.value().source()).seatIndex())
                .thenComparingLong(fact -> fact.id()))
            .map(RecordedFact::value);
    }
}
