package net.methanium.veiled.game.mechanics.action.mutation;

import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.ability;
import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.pair;
import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.session;
import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.target;
import static net.methanium.veiled.game.fixtures.TestSessionFactory.recordSuccessfulExecution;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.game.fixtures.TestAbilityDefinition;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.TargetRule;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeView;
import net.methanium.veiled.game.mechanics.ability.target.TargetSearchInputs;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.target.TargetValidationContext;
import net.methanium.veiled.game.mechanics.action.ActionMutationCatalogue;
import net.methanium.veiled.game.mechanics.action.ActionMutationCatalogue.SearchBoundary;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

class MutationTargetSearchTest {
    @Test
    void fallbackFindsAReversedPairAfterEverySampleMisses() {
        var session = session("misdirector", "monk", "imp");
        var actor = session.players().getFirst();
        var misdirector = ability(actor, "misdirector_redirect");
        var spec = misdirector.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, misdirector));
        var expected = pair(session, 2, 1);
        var wrongOrder = pair(session, 1, 2);
        var context = testContext(session, spec, (check, target) -> expected.equals(target));
        var attempts = new AtomicInteger();
        var search = MutationTargetSearch.begin(context, spec, new TargetSearchInputs(session), null, ignored ->
            ExactWork.once(() -> {
                attempts.incrementAndGet();
                return wrongOrder;
            }));

        assertFalse(search.advance(new ResolutionWorkBudget(0)));
        assertEquals(0, attempts.get());
        assertEquals(Optional.of(expected), finish(search, 1));
        assertEquals(12, attempts.get());
    }

    @Test
    void publicAndAuthoritativeLifeProduceDifferentWitnesses() {
        var session = session("monk", "imp", "soldier");
        var monk = ability(session.players().getFirst(), "monk_protect");
        var hiddenDead = session.players().get(1);
        hiddenDead.markDead();
        assertTrue(session.presentation().publiclyAlive(hiddenDead.id()));
        var living = TargetSpec.player(true, false).withExcludedPlayers(Set.of(session.players().get(2).id()));
        var publicLiving = living.withLifeView(TargetLifeView.PUBLIC);

        assertEquals(Optional.empty(), finish(missAllSamples(session, monk, living), 1));
        assertEquals(Optional.of(target(session, 1)), finish(missAllSamples(session, monk, publicLiving), 1));
    }

    @Test
    void allowedRolesLimitTheFallbackDomain() {
        var session = session("gambler", "imp", "soldier");
        var gambler = ability(session.players().getFirst(), "gambler_guess");
        var spec = new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false)
            .withAllowedRoles(Set.of("soldier")).withExcludedPlayers(Set.of(session.players().get(2).id()));
        var expected = new AbilityTarget.PlayerRoleGuessTarget(session.players().get(1).id(), "soldier");

        assertEquals(Optional.of(expected), finish(missAllSamples(session, gambler, spec), 1));
        assertEquals(Optional.empty(), finish(missAllSamples(session, gambler, spec.withAllowedRoles(Set.of())), 1));
    }

    @Test
    void textFallbackUsesOnlyTheCapturedContentSuppliedDomain() {
        var session = session("monk", "imp");
        var spec = new TargetSpec(TargetInputKind.TEXT, 0, 0, false, false);
        var expected = new AbilityTarget.TextTarget("generated");
        var context = testContext(session, spec, (check, target) -> expected.equals(target));
        var inputs = new TargetSearchInputs(session);
        var generated = new ArrayList<>(List.of("generated"));
        var admission = new ReplacementAdmissionRule() {
            @Override
            public boolean permits(GameSession match, GamePlayer actor, AbilityDefinition replacement) {
                return true;
            }

            @Override
            public ExactWork<List<String>> beginGeneratedText(TargetValidationContext check) {
                return ExactWork.once(() -> generated);
            }
        };
        assertEquals(Optional.empty(), finish(MutationTargetSearch.begin(context, spec, inputs, null), 1));

        var work = MutationTargetSearch.begin(context, spec, inputs, admission, ignored -> ExactWork.once(() -> {
            generated.clear();
            return new AbilityTarget.TextTarget("invalid");
        }));
        assertEquals(Optional.of(expected), finish(work, 1));
    }

    @Test
    void tribunalFallbackUsesOnlyTheEligibleCountedVoter() {
        var session = session("tribunal", "monk", "soldier", "poisoner");
        var actor = session.players().getFirst();
        var tribunal = ability(actor, "tribunal_kill");
        SessionTestAccess.beginLaterNight(session, 0);
        recordSuccessfulExecution(session, 3, 1, 9);
        var voter = session.players().get(2).id();
        var executed = session.players().get(3).id();
        session.ledger().vote(session.factContext(), new VoteRecord(session.round(), 9, executed, voter,
            VoteIntent.NO, true, false, false, true, null, null));
        var spec = tribunal.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, tribunal));

        assertEquals(Optional.of(target(session, 2)), finish(missAllSamples(session, tribunal, spec), 1));
    }

    @Test
    void fallbackSkipsAThirdConsecutiveMonkTarget() {
        var session = session("monk", "imp", "soldier");
        var actor = session.players().getFirst();
        var monk = ability(actor, "monk_protect");
        var repeated = target(session, 1);
        for (int round = 0; round < 2; round++) {
            session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(actor.id(),
                monk.instanceId(), "monk_protect", AbilityDecisionRecord.DecisionKind.SELECTED, repeated));
            SessionTestAccess.advanceRound(session);
        }
        var spec = monk.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, monk));

        assertEquals(Optional.of(target(session, 2)), finish(missAllSamples(session, monk, spec), 1));
    }

    @Test
    void cancellationStopsAnIncompleteSearch() {
        var session = session("monk", "imp");
        var actor = session.players().getFirst();
        var monk = ability(actor, "monk_protect");
        var search = ActionMutationCatalogue.beginCandidates(session, actor, monk, session.round(), false,
            SearchBoundary.capture(session, actor, monk));

        assertFalse(search.advance(new ResolutionWorkBudget(1)));
        search.cancel();

        assertThrows(IllegalStateException.class, () -> search.advance(new ResolutionWorkBudget(100)));
    }

    private static ExactWork<Optional<AbilityTarget>> missAllSamples(GameSession session, AbilityInstance ability, TargetSpec spec) {
        var context = new TargetValidationContext(session, session.players().getFirst(), ability, spec.lifeView());
        return MutationTargetSearch.begin(context, spec, new TargetSearchInputs(session), null,
            ignored -> ExactWork.completed(null));
    }

    private static TargetValidationContext testContext(GameSession session, TargetSpec spec, TargetRule rule) {
        var fixture = TestAbilityDefinition.create("mutation_target", "test", "test", AbilityTrigger.ACTIVE_NIGHT,
            ActionWindow.NIGHT, ResolutionTiming.IMMEDIATE, ResolutionStep.CONTROL, OwnerLifePolicy.ALIVE_OR_DEAD,
            rule, spec, TriggerInteraction.AUTOMATIC);
        return new TargetValidationContext(session, session.players().getFirst(), new AbilityInstance(fixture), spec.lifeView());
    }

    private static <T> T finish(ExactWork<T> search, int slice) {
        for (int attempt = 0; attempt < 500; attempt++) {
            if (search.advance(new ResolutionWorkBudget(slice))) return search.completedValue();
        }
        throw new AssertionError("Search exceeded the test budget");
    }
}
