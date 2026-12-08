package net.methanium.veiled.game.content.core.roles.policies;

import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.history.life.ExecutionOrigin;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.mechanics.death.life.ExecutionSubstitutionRule;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public record ScapegoatSubstitution(UUID original, UUID substitute, ExecutionOrigin origin, long deathBatchId)
        implements RuleCommitmentFact {
    public static Optional<ExecutionSubstitutionRule.Completion> prepare(GameSession session, GamePlayer candidate,
            ExecutionRecord prevented) {
        if (session.statuses().hasFlag(candidate, StatusFlag.DUD_ABILITIES)
                || session.ledger().factValues(ScapegoatSubstitution.class).stream()
                    .anyMatch(used -> used.substitute().equals(candidate.id()))) return Optional.empty();

        return Optional.of(settled -> new ScapegoatSubstitution(prevented.player(), settled.player(),
            settled.origin(), settled.deathBatchId()));
    }
}
