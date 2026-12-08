package net.methanium.veiled.game.mechanics.death.rules;

import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.life.LethalReplacementRecord;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.session.state.GameSession;

public record ReplacementDeathEvidence(UUID victim, LethalAttempt attack, LethalReplacementRecord replacement,
        AfterTransformations capture) {
    @FunctionalInterface
    public interface AfterTransformations {
        Committed capture(GameSession session, long attackFactId, long replacementFactId);
    }

    @FunctionalInterface
    public interface Committed {
        Optional<? extends HistoryFact> evidence(DeathSettlementContribution.CommittedDeath death);
    }
}
