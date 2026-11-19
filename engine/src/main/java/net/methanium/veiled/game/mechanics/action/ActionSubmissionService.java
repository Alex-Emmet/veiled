package net.methanium.veiled.game.mechanics.action;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import java.util.List;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.intent.ActionOutcome;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public final class ActionSubmissionService {
    private final GameSession session;
    private final AbilityExecutor executor;

    public ActionSubmissionService(GameSession session, AbilityExecutor executor) {
        this.session = session;
        this.executor = executor;
    }

    public ActionOutcome executeImmediate(GamePlayer player, AbilityInstance ability, AbilityTarget target,
            net.methanium.veiled.game.knowledge.information.lunatic.DecisionOrigin origin) {
        var executionId = ActionExecutionId.create();
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION) ability.consume();
        var result = executor.execute(new AbilityIntent(player.id(), ability.instanceId(), target), null, executionId);
        session.applyAbilityResolutions(List.of(result), DeathCause.ABILITY);
        if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.AbilityResolved(player.id(), ability.definition().id(), target, result.successful())));
        if (result.successful() && ability.definition().actionVisibility() == ActionVisibility.PUBLIC) {
            session.ledger().publicAction(session.factContext(), new PublicActionRecord(session.round(), session.currentTick(),
                player.id(), ability.definition().id(), target));
        }
        if (ability.nature() == AbilityNature.APPARENT && ability.definition().id().equals("hostage_kill")) {
            session.apparentRoles().state(player.id()).hostageOrderRound = session.round();
            session.lunaticObservations().accepted(player, ability, NightDecisionState.SELECTED, target, false, origin);
        }
        return result.successful() && ability.definition().actionVisibility() == ActionVisibility.PUBLIC
            ? ActionOutcome.PUBLIC : ActionOutcome.ACTOR_ONLY;
    }
}
