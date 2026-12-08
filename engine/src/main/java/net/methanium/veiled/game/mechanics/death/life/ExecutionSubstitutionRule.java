package net.methanium.veiled.game.mechanics.death.life;

import java.util.Optional;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

@FunctionalInterface
public interface ExecutionSubstitutionRule {
    Optional<Completion> prepare(GameSession session, GamePlayer candidate, ExecutionRecord prevented);

    @FunctionalInterface
    interface Completion {
        HistoryFact evidence(ExecutionRecord settled);
    }
}
