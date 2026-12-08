package net.methanium.veiled.game.mechanics.action;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Function;
import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.synergy.RoleCapabilities;
import net.methanium.veiled.game.content.role.synergy.RoleCapability;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetSearchInputs;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.target.TargetValidationContext;
import net.methanium.veiled.game.mechanics.action.mutation.MutationTargetSearch;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

/** Replacements use the original action's settlement point and the replacement's validated input. */
public final class ActionMutationCatalogue {
    private ActionMutationCatalogue() {}
    public record Mutation(AbilityInstance ability, AbilityTarget target, GameEvent event) {}
    public record MutationFact(java.util.UUID actor, String originalAbility, AbilityTarget originalTarget,
        String mutatedAbility, AbilityTarget mutatedTarget) implements PassiveEvidenceFact {}

    public record SearchBoundary(TargetSearchInputs inputs, AbilityInstance attachedAbility) {
        public static SearchBoundary capture(GameSession session, GamePlayer actor, AbilityInstance original) {
            return new SearchBoundary(new TargetSearchInputs(session), actor.abilities().contains(original) ? original : null);
        }

        public boolean current(GameSession session, GamePlayer actor) {
            return inputs.matches(session) && (attachedAbility == null || actor.abilities().contains(attachedAbility));
        }
    }

    /** A null result means the admitted search inputs changed before completion. */
    public static ExactWork<Mutation> beginMutation(GameSession session, GamePlayer actor, AbilityInstance original,
            AbilityTarget originalTarget, GameEvent event, int selectedRound, SearchBoundary boundary) {
        var unchanged = new Mutation(original, originalTarget, event);
        if (original.nature() == AbilityNature.APPARENT || !mayMutate(session, actor, originalTarget))
            return ExactWork.completed(unchanged);

        int denominator = session.content().ruleContributions().actionMutation().chanceDenominator(session);
        return ExactWork.once(() -> boundary.current(session, actor) && session.random().betweenInclusive(1, denominator) == 1)
            .then(mutate -> {
                if (!boundary.current(session, actor)) return ExactWork.completed(null);
                if (!mutate) return ExactWork.completed(unchanged);
                return beginSearch(session, actor, original, selectedRound, false, boundary, candidates -> {
                    var replacements = candidates.stream()
                        .filter(candidate -> !candidate.ability().definition().id().equals(original.definition().id())).toList();
                    return replacements.isEmpty() ? unchanged : session.random().choose(replacements);
                });
            });
    }

    public static boolean mayMutate(GameSession session, GamePlayer actor, AbilityTarget target) {
        var mutation = session.content().ruleContributions().actionMutation();
        return mutation.participates(session, actor) || target.explicitPlayers().stream().map(session::findPlayer)
            .anyMatch(player -> player != null && player.alive() && mutation.participates(session, player));
    }

    public static List<Mutation> candidates(GameSession session, GamePlayer actor, AbilityInstance original,
            int selectedRound, boolean informationOnly) {
        return beginCandidates(session, actor, original, selectedRound, informationOnly,
            SearchBoundary.capture(session, actor, original)).finishBlocking();
    }

    /** A null result denotes a stale action. An empty list denotes an exhausted candidate domain. */
    public static ExactWork<List<Mutation>> beginCandidates(GameSession session, GamePlayer actor, AbilityInstance original,
            int selectedRound, boolean informationOnly, SearchBoundary boundary) {
        if (original.nature() == AbilityNature.APPARENT) return ExactWork.completed(List.of());
        return beginSearch(session, actor, original, selectedRound, informationOnly, boundary, Function.identity());
    }

    private static <T> ExactWork<T> beginSearch(GameSession session, GamePlayer actor, AbilityInstance original,
            int selectedRound, boolean informationOnly, SearchBoundary boundary, Function<List<Mutation>, T> finish) {
        return new ExactWork.Cancellable<>("Cancelled replacement target search") {
            private ExactWork<T> scan = prepareCandidates(session, actor, original, selectedRound, informationOnly,
                boundary.inputs()).map(finish);
            private Optional<T> result;

            @Override
            public T completedValue() {
                if (result == null || isCancelled()) throw new IllegalStateException("Replacement search is incomplete");
                return result.orElse(null);
            }

            @Override
            protected void cancelPending() {
                if (scan != null) scan.cancel();
                scan = null;
            }

            @Override
            protected boolean advanceActive(ResolutionWorkBudget budget) {
                if (result != null) return true;
                if (!boundary.current(session, actor)) {
                    cancelPending();
                    result = Optional.empty();
                    return true;
                }
                if (!scan.advance(budget)) return false;
                result = Optional.of(scan.completedValue());
                return true;
            }
        };
    }

    private static ExactWork<List<Mutation>> prepareCandidates(GameSession session, GamePlayer actor, AbilityInstance original,
            int selectedRound, boolean informationOnly, TargetSearchInputs inputs) {
        var ids = new TreeSet<String>();
        return ExactWork.forEach(session.possibleRoleIds(), role -> ids.addAll(session.content().role(role).abilityIds()))
            .then(ignored -> ExactWork.sequence(new ArrayList<>(ids),
                id -> prepareCandidate(session, actor, original, selectedRound, informationOnly, inputs, id)));
    }

    private static ExactWork<Mutation> prepareCandidate(GameSession session, GamePlayer actor, AbilityInstance original,
            int selectedRound, boolean informationOnly, TargetSearchInputs inputs, String id) {
        var definition = session.content().ability(id);
        var contributions = session.content().ruleContributions();
        if (!contributions.actionMutation().allows(definition, informationOnly)) return ExactWork.completed(null);
        var admission = contributions.replacementAdmissions().get(id);
        if (admission != null && !admission.permits(session, actor, definition)) return ExactWork.completed(null);
        if (definition.trigger() != AbilityTrigger.ACTIVE_DAY && definition.trigger() != AbilityTrigger.ACTIVE_NIGHT
                && definition.trigger() != AbilityTrigger.EACH_NIGHT) return ExactWork.completed(null);
        if (informationOnly && definition.dysfunctionPolicy() != DysfunctionPolicy.UNRELIABLE_INFORMATION)
            return ExactWork.completed(null);
        if (definition.availabilityRule() == AbilityAvailability.NOT_FIRST_NIGHT && selectedRound == 0) return ExactWork.completed(null);
        if (selectedRound == 0 && RoleCapabilities.abilityHas(id, RoleCapability.REQUIRES_LATER_NIGHT)) return ExactWork.completed(null);
        if (definition.availabilityRule() == AbilityAvailability.EVERY_SECOND_NIGHT && selectedRound % 2 != 1) return ExactWork.completed(null);
        if (actor.effectiveTeam() != Team.BAD && RoleCapabilities.abilityHas(id, RoleCapability.INSTIGATOR_NIGHT_KILL))
            return ExactWork.completed(null);
        if (definition.resolutionTiming() == ResolutionTiming.NIGHT_LOCK
                && original.definition().resolutionTiming() != ResolutionTiming.NIGHT_LOCK) return ExactWork.completed(null);

        var ability = new AbilityInstance(original.instanceId(), definition, original.roleGeneration());
        ability.setExecutionMode(original.executionMode());
        ability.memory().copyFrom(original.memory());
        GameEvent event = definition.trigger() == AbilityTrigger.EACH_NIGHT
            ? new GameEvent.NightStep(selectedRound, definition.resolutionStep()) : null;
        if (!canTrigger(session, actor, ability, event)) return ExactWork.completed(null);

        var spec = definition.effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
        var context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        return MutationTargetSearch.begin(context, spec, inputs, admission)
            .map(target -> target.map(chosen -> new Mutation(ability, chosen, event)).orElse(null));
    }

    public static ExactWork<Boolean> beginStillLegal(GameSession session, GamePlayer actor, Mutation mutation) {
        var ability = mutation.ability();
        var definition = ability.definition();
        if (!stillPermitted(session, actor, mutation)) return ExactWork.completed(false);
        var spec = definition.effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
        var context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        return AbilityTargetValidator.beginValidation(context, spec, mutation.target());
    }

    public static boolean stillPermitted(GameSession session, GamePlayer actor, Mutation mutation) {
        var definition = mutation.ability().definition();
        var rule = session.content().ruleContributions().replacementAdmissions().get(definition.id());
        return (rule == null || rule.permits(session, actor, definition))
            && canTrigger(session, actor, mutation.ability(), mutation.event());
    }

    private static boolean canTrigger(GameSession session, GamePlayer actor, AbilityInstance ability, GameEvent event) {
        return new AbilityExecutor(session).canTrigger(actor, ability, event)
            && (event == null || ability.definition().eventRule().matches(session, actor, ability, event));
    }
}
