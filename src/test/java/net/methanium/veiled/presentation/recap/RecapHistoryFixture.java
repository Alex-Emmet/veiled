package net.methanium.veiled.presentation.recap;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.ActionResolutionStatus;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.meeting.BallotCheckpointRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class RecapHistoryFixture {
    public final GameSession session = TestSessionFactory.createConfiguredRoles(
        "chef", "imp", "soldier", "washerwoman", "librarian");
    public final UUID actor = session.players().get(0).id();
    public final UUID target = session.players().get(1).id();
    public final FactContext night = new FactContext(0, MatchPhase.NIGHT_RESOLUTION, 1);
    public final FactContext meeting = new FactContext(1, MatchPhase.MEETING, 2);
    public final NominationRecord nomination = new NominationRecord(1, 2, actor, target, 42);
    public final BallotCheckpointRecord checkpoint = new BallotCheckpointRecord(nomination.nominationId(),
        List.of(actor, target), List.of(new BallotCheckpointRecord.Row(actor, VoteIntent.YES, EffectiveVoteState.NO,
            BaseVoteCause.DEVOURED, List.of())), 0, 5, 3, false);
    private final ActionExecutionId execution = ActionExecutionId.create();
    private final UUID ability = UUID.randomUUID();

    public AbilityDecisionRecord selection() {
        return new AbilityDecisionRecord(actor, ability, "chef_info", AbilityDecisionRecord.DecisionKind.SELECTED,
            new AbilityTarget.PlayerTarget(target), AbilityTrigger.ACTIVE_NIGHT, execution);
    }

    public NightStatusApplicationRecord poison(UUID victim) {
        return new NightStatusApplicationRecord(0, 1, actor, ability, "chef_info", victim, "poisoned");
    }

    public ActionResolutionRecord resolution(long effectId) {
        return new ActionResolutionRecord(execution, actor, ability, "chef_info", 0,
            MatchPhase.NIGHT_SELECTION, ActionResolutionStatus.APPLIED, List.of(effectId));
    }
}
