package net.methanium.veiled.game.mechanics.ability.target;

import java.util.Iterator;
import java.util.List;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.search.TargetCandidateDomain;
import net.methanium.veiled.game.mechanics.ability.target.search.TargetCandidateDomain.ListOrder;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public final class TargetFeasibility {
    public enum State { YES, NO, PENDING }

    private final GameSession session;
    private final GamePlayer actor;
    private final AbilityInstance ability;
    private final TargetSpec spec;
    private TargetSearchInputs inputs;
    private ExactWork<Boolean> search;
    private State state = State.PENDING;
    private boolean cancelled;

    private TargetFeasibility(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        this.session = session;
        this.actor = actor;
        this.ability = ability;
        this.spec = spec;
    }

    public State state() { return state; }

    public State advance(ResolutionWorkBudget budget) {
        if (cancelled) throw new IllegalStateException("Cancelled target feasibility search");
        if (inputs == null || !inputs.matches(session)) {
            if (search != null) search.cancel();
            inputs = new TargetSearchInputs(session);
            search = beginSearch();
            state = State.PENDING;
        }
        if (state == State.PENDING && search.advance(budget)) {
            state = search.completedValue() ? State.YES : State.NO;
        }
        return state;
    }

    public void cancel() {
        cancelled = true;
        if (search != null) search.cancel();
    }

    static TargetFeasibility begin(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        return new TargetFeasibility(session, actor, ability, spec);
    }

    private ExactWork<Boolean> beginSearch() {
        // Text is supplied by the player and has no finite feasibility domain.
        if (spec.kind() == TargetInputKind.TEXT) return ExactWork.completed(true);

        var context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        var rule = ability.definition().targetRule();
        if (spec.kind() == TargetInputKind.PLAYER_LIST && rule instanceof PlayerListAvailabilityRule listRule) {
            return listRule.beginLegalTargetList(context, spec, inputs.seats());
        }

        // Generated candidates satisfy the captured target spec before the ability-specific check.
        return TargetCandidateDomain.begin(context, spec, inputs::seats, ExactWork.completed(List.of())).then(domain ->
            DomainSearch.any(domain.candidates(session.random(), false, ListOrder.COMBINATIONS),
                candidate -> ExactWork.completed(rule.valid(context, candidate))));
    }

    public static Iterator<? extends AbilityTarget> candidates(GameSession session, GamePlayer actor,
            AbilityInstance ability, TargetSpec spec, boolean randomOrder) {
        var context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        return TargetCandidateDomain.begin(context, spec, session::playersBySeat, ExactWork.completed(List.of())).finishBlocking()
            .candidates(session.random(), randomOrder, ListOrder.COMBINATIONS);
    }

}
