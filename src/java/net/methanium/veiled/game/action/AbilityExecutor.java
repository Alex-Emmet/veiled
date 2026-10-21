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

    public boolean canTrigger(GamePlayer actor, AbilityInstance ability, GameEvent event) {
        AbilityDefinition definition = ability.definition();
        if (!ownerMayResolve(actor, definition, event, false) || !ability.hasUses()) return false;
        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, actor, ability, event))) return false;
        return !session.suppressions().blocked(actor, ability)
            && (!session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
                || definition.actionWindow() == net.methanium.veiled.game.ability.ActionWindow.NONE);
    }

    private AbilityResolution executeInternal(AbilityIntent intent, GameEvent event, boolean pending) {
        GamePlayer actor = session.player(intent.actorId());
        AbilityInstance ability = session.findAbility(actor, intent.abilityInstanceId());
        AbilityDefinition definition = ability.definition();

        boolean paidAtSelection = definition.consumptionTiming() == ConsumptionTiming.ON_SELECTION
            || definition.consumptionTiming() == ConsumptionTiming.ON_LOCK;
        if (!ownerMayResolve(actor, definition, event, pending) || (!paidAtSelection && !ability.hasUses())) {
            return failed(ability, intent);
        }

        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, actor, ability, event))) {
            return failed(ability, intent);
        }

        if (session.suppressions().blocked(actor, ability)
                || session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
                    && definition.actionWindow() != net.methanium.veiled.game.ability.ActionWindow.NONE) {
            consumeAttemptIfNeeded(ability);
            ResolutionAccumulator output = new ResolutionAccumulator();
            output.notice(new PlayerNoticeEffect(actor.id(), "feedback.veiled.action.interfered"));
            return new AbilityResolution(ability, intent, output, false);
        }

        if (definition.targetValidationPolicy() == TargetValidationPolicy.SELECTION_AND_RESOLUTION
                && !validTarget(actor, ability, intent.target())) {
            consumeAttemptIfNeeded(ability);
            return failed(ability, intent);
        }

        consumeAttemptIfNeeded(ability);
        boolean devoured = session.statuses().hasFlag(actor, StatusFlag.DUD_ABILITIES);
        boolean dud = ability.executionMode() == AbilityExecutionMode.DUD || devoured;
        boolean poisoned = session.statuses().hasFlag(actor, StatusFlag.POISONED);
        if (poisoned && definition.dysfunctionPolicy() == DysfunctionPolicy.NO_EFFECT) {
            if (definition.consumptionTiming() == ConsumptionTiming.ON_SUCCESS) ability.consume();
            session.audit("ability_resolution", intent.abilityInstanceId() + ":poisoned");
            return new AbilityResolution(ability, intent, new ResolutionAccumulator(), true);
        }
        boolean unreliableInformation = definition.dysfunctionPolicy() == DysfunctionPolicy.UNRELIABLE_INFORMATION
            && (dud || poisoned);
        if (dud && definition.dysfunctionPolicy() == DysfunctionPolicy.NO_EFFECT) {
            if (definition.consumptionTiming() == ConsumptionTiming.ON_SUCCESS) ability.consume();
            return new AbilityResolution(ability, intent, new ResolutionAccumulator(), true);
        }
        ResolutionAccumulator output = new ResolutionAccumulator();
        if (unreliableInformation) {
            java.util.Set<net.methanium.veiled.game.information.InformationUnreliabilityCause> causes = new java.util.LinkedHashSet<>();
            if (dud) causes.add(net.methanium.veiled.game.information.InformationUnreliabilityCause.DUD_ABILITY);
            if (poisoned) causes.add(net.methanium.veiled.game.information.InformationUnreliabilityCause.POISONED);
            if (devoured) causes.add(net.methanium.veiled.game.information.InformationUnreliabilityCause.DEVOURED);
            output.forceUnreliableInformation(causes);
        }
        ResolutionContext context = new ResolutionContext(session, ability, event, intent.actorId(), unreliableInformation);
        boolean success = definition.effect().resolve(context, intent, output);
        output.registrationTrace(context.registration().trace());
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

        if (success && definition.consumptionTiming() == ConsumptionTiming.ON_SUCCESS) {
            ability.consume();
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
