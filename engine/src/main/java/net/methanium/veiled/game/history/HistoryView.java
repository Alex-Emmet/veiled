package net.methanium.veiled.game.history;

import java.util.List;
import java.util.Optional;
import net.methanium.veiled.game.history.information.KnowledgeGrantRecord;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.role.PlayerInitialState;
import net.methanium.veiled.game.history.role.RoleChangeRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;

public interface HistoryView {
    List<RecordedFact<?>> timeline();
    List<DeathRecord> deaths();
    List<ExecutionRecord> executions();
    List<PlayerInitialState> initialPlayers();
    List<KnowledgeGrantRecord> knowledgeGrants();
    List<NightLethalAttemptRecord> lethalAttempts();
    List<NominationRecord> nominations();
    Optional<MatchOutcomeRecord> outcome();
    List<RoleChangeRecord> roleChanges();
    List<NightStatusApplicationRecord> statusApplications();
    List<VoteOutcomeRecord> voteOutcomes();
    List<VoteRecord> votes();
}
