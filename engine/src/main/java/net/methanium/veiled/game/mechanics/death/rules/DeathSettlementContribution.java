package net.methanium.veiled.game.mechanics.death.rules;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.session.state.GameSession;

public interface DeathSettlementContribution {
    default Optional<? extends HistoryFact> evidence(GameSession session, CommittedDeath death) {
        return Optional.empty();
    }

    default void afterBatch(GameSession session, List<DeathRecord> deaths, Map<UUID, DeathRequest> requests) {}

    record CommittedDeath(DeathRequest request, DeathRecord record, long factId) {}
}
