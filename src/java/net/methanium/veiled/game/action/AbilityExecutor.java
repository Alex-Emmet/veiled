package net.methanium.veiled.game.action;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.TargetValidationPolicy;
import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.ability.AbilityExecutionMode;
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.ability.TargetSpecValidator;
import net.methanium.veiled.game.ability.TargetValidationContext;
import net.methanium.veiled.game.ability.AbilityTargetValidator;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.status.StatusFlag;

public final class AbilityExecutor {
    private final GameSession session;

    public AbilityExecutor(GameSession session) {
        this.session = session;
    }

    public AbilityResolution execute(AbilityIntent intent, GameEvent event) {
        return executeInternal(intent, event, false);
    }

    public AbilityResolution executePending(AbilityIntent intent) {
        return executeInternal(intent, null, true);
    }

    public AbilityResolution executeLocked(LockedNightAction action) {
        return executeInternal(action.intent(), action.event(), true, action.ability(), action.selectedRound(), action.selectionSpec());
    }

    public boolean canTrigger(GamePlayer actor, AbilityInstance ability, GameEvent event) {
        if (ability.nature() == net.methanium.veiled.game.ability.AbilityNature.APPARENT) return false;
        if (!net.methanium.veiled.game.role.synergy.RoleCapabilities.teamAllows(actor, ability)) return false;
        if (net.methanium.veiled.game.core.CoreProposedCommitments.replacedNightAttack(session, actor, ability)) return false;
        AbilityDefinition definition = ability.definition();
        if (!ownerMayResolve(actor, definition, event, false) || !ability.hasUses()) return false;
        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, actor, ability, event))) return false;
        return !session.suppressions().blocked(actor, ability)
            && (!session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
                || definition.actionWindow() == net.methanium.veiled.game.ability.ActionWindow.NONE);
    }

    private AbilityResolution executeInternal(AbilityIntent intent, GameEvent event, boolean pending) {
        return executeInternal(intent, event, pending, null, null, null);
    }

    private AbilityResolution executeInternal(AbilityIntent intent, GameEvent event, boolean pending,
            AbilityInstance lockedAbility, Integer selectedRound, TargetSpec selectionSpec) {
        GamePlayer actor = session.player(intent.actorId());
        AbilityInstance ability = lockedAbility == null ? session.findAbility(actor, intent.abilityInstanceId()) : lockedAbility;
        if (ability.nature() == net.methanium.veiled.game.ability.AbilityNature.APPARENT)
            return new AbilityResolution(ability, intent, new ResolutionAccumulator(), true);
        AbilityDefinition definition = ability.definition();

        boolean paidAtSelection = definition.consumptionTiming() == ConsumptionTiming.ON_SELECTION
            || definition.consumptionTiming() == ConsumptionTiming.ON_LOCK;
        if (!net.methanium.veiled.game.role.synergy.RoleCapabilities.teamAllows(actor, ability)) return failed(ability, intent);
        if (!ownerMayResolve(actor, definition, event, pending) || (!paidAtSelection && !ability.hasUses())) {
            return failed(ability, intent);
        }

        if (selectedRound == null && !definition.availabilityRule().available(new AbilityAvailabilityContext(session, actor, ability, event))) {
            return failed(ability, intent);
        }

        if (session.selectedRoles().suppress(actor, ability) || session.suppressions().blocked(actor, ability)
                || session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
                    && definition.actionWindow() != net.methanium.veiled.game.ability.ActionWindow.NONE) {
            consumeAttemptIfNeeded(ability);
            ResolutionAccumulator output = new ResolutionAccumulator();
            output.notice(new PlayerNoticeEffect(actor.id(), "feedback.veiled.action.interfered"));
            return new AbilityResolution(ability, intent, output, false);
        }

        if (definition.targetValidationPolicy() == TargetValidationPolicy.SELECTION_AND_RESOLUTION
                && !(selectionSpec == null ? validTarget(actor, ability, intent.target())
                    : TargetSpecValidator.valid(session, actor, selectionSpec, intent.target()))) {
            consumeAttemptIfNeeded(ability);
            return failed(ability, intent);
        }

        var originalSelection = intent.target();
        consumeAttemptIfNeeded(ability);
        AbilityInstance originalAbility = ability;
        AbilityIntent originalIntent = intent;
        var mutation = ActionMutationCatalogue.mutate(session, actor, ability, intent.target(), event,
            selectedRound == null ? session.round() : selectedRound);
        if (mutation.ability() != ability) {
            ability = mutation.ability();
            definition = ability.definition();
            intent = new AbilityIntent(intent.actorId(), ability.instanceId(), mutation.target());
            event = mutation.event();
        }
        boolean devoured = session.statuses().hasFlag(actor, StatusFlag.DUD_ABILITIES);
        boolean dud = ability.executionMode() == AbilityExecutionMode.DUD || devoured;
        boolean poisoned = session.statuses().hasFlag(actor, StatusFlag.POISONED);
        boolean unreliableInformation = definition.dysfunctionPolicy() == DysfunctionPolicy.UNRELIABLE_INFORMATION
            && (dud || poisoned);
        if (dud && definition.dysfunctionPolicy() == DysfunctionPolicy.NO_EFFECT) {
            if (originalAbility.definition().consumptionTiming() == ConsumptionTiming.ON_SUCCESS) originalAbility.consume();
            return new AbilityResolution(ability, intent, new ResolutionAccumulator(), true);
        }
        if (ability == originalAbility) intent = session.selectedRoles().rewrite(intent, ability, selectedRound == null ? session.round() : selectedRound);
        ResolutionAccumulator output = new ResolutionAccumulator();
        if (ability != originalAbility) output.causalFact(new ActionMutationCatalogue.MutationFact(actor.id(),
            originalAbility.definition().id(), originalIntent.target(), definition.id(), intent.target()));
        if (unreliableInformation) {
            java.util.Set<net.methanium.veiled.game.information.InformationUnreliabilityCause> causes = new java.util.LinkedHashSet<>();
            if (dud) causes.add(net.methanium.veiled.game.information.InformationUnreliabilityCause.DUD_ABILITY);
            if (poisoned) causes.add(net.methanium.veiled.game.information.InformationUnreliabilityCause.POISONED);
            if (devoured) causes.add(net.methanium.veiled.game.information.InformationUnreliabilityCause.DEVOURED);
            output.forceUnreliableInformation(causes);
        }
        ResolutionContext context = new ResolutionContext(session, ability, event, intent.actorId(), unreliableInformation,
            selectedRound == null ? session.round() : selectedRound, originalSelection);
        boolean success = definition.effect().resolve(context, intent, output);
        session.selectedRoles().finishRewrite(originalAbility.instanceId(), success, output);
        output.registrationTrace(java.util.stream.Stream.concat(output.registrationTrace().stream(),
            context.registration().trace().stream()).distinct().toList());
        if (!success && output.hasGameplayEffects()) {
            session.audit("discarded_failed_ability_effects", definition.id() + ":" + ability.instanceId());
        }

        if (success && definition.dysfunctionPolicy() == DysfunctionPolicy.UNRELIABLE_INFORMATION) {
            if (output.hasUnsafeMechanicalEffects()) {
                throw new IllegalStateException("Unreliable information ability " + definition.id()
                    + " produced an unsafe mechanical effect");
            }
            if (output.observations().stream().anyMatch(request ->
                    request.modificationPolicy() == net.methanium.veiled.game.information.InformationModificationPolicy.FIXED)) {
                throw new IllegalStateException("Unreliable information ability " + definition.id()
                    + " produced a FIXED observation");
            }
            for (var request : output.observations()) {
                if (request.modificationPolicy() != net.methanium.veiled.game.information.InformationModificationPolicy.MODIFIABLE) {
                    throw new IllegalStateException("Unreliable information ability " + definition.id()
                        + " produced a non-modifiable observation");
                }
                request.domain().validatedCandidates(session, request);
            }
        }

        if (success && originalAbility.definition().consumptionTiming() == ConsumptionTiming.ON_SUCCESS) {
            originalAbility.consume();
        }

        session.audit("ability_resolution", intent.abilityInstanceId() + ":" + success);
        return new AbilityResolution(ability, intent, output, success);
    }

    private boolean validTarget(GamePlayer actor, AbilityInstance ability, net.methanium.veiled.game.ability.AbilityTarget target) {
        TargetSpec spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
        return AbilityTargetValidator.valid(session, actor, ability, spec, target);
    }

    private void consumeAttemptIfNeeded(AbilityInstance ability) {
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_RESOLUTION_ATTEMPT) {
            ability.consume();
        }
    }

    private boolean ownerMayResolve(GamePlayer actor, AbilityDefinition definition, GameEvent event, boolean pending) {
        if (pending && !actor.alive()) {
            return definition.pendingDeathPolicy() == net.methanium.veiled.game.ability.PendingActionDeathPolicy.RESOLVE_AFTER_DEATH;
        }
        return switch (definition.ownerLifePolicy()) {
            case ALIVE_ONLY -> actor.alive();
            case DEAD_ONLY -> !actor.alive();
            case ALIVE_OR_DEAD -> true;
            case ON_DEATH_ONLY -> event instanceof GameEvent.PlayerDied died
                && died.player().equals(actor.id())
                || event instanceof GameEvent.PlayerExecuted resolved && resolved.execution().player().equals(actor.id());
        };
    }

    private AbilityResolution failed(AbilityInstance ability, AbilityIntent intent) {
        session.audit("ability_resolution", intent.abilityInstanceId() + ":false");
        return new AbilityResolution(ability, intent, new ResolutionAccumulator(), false);
    }
}
