package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration.Production;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.ActionMutationCatalogue;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PlayerNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public final class AbilityExecutor {
    private final GameSession session;
    private java.util.Map<java.util.UUID, net.methanium.veiled.game.knowledge.memory.RuntimeMemory> stageMemory;

    public static final class EvaluationStage {
        private final java.util.Map<java.util.UUID, net.methanium.veiled.game.knowledge.memory.RuntimeMemory> memory = new java.util.HashMap<>();
    }
    public EvaluationStage newEvaluationStage() { return new EvaluationStage(); }
    public <T> T inStage(EvaluationStage stage, java.util.function.Supplier<T> operation) {
        if (stageMemory != null) throw new IllegalStateException("Nested evaluation stage");
        stageMemory = stage.memory;
        try { return operation.get(); } finally { stageMemory = null; }
    }
    public void beginStage() { stageMemory = new java.util.HashMap<>(); }
    public void endStage() { stageMemory = null; }

    public AbilityExecutor(GameSession session) {
        this.session = session;
    }

    public AbilityResolution execute(AbilityIntent intent, GameEvent event) {
        return begin(intent, event).finishBlocking();
    }

    public ExactWork<AbilityResolution> begin(AbilityIntent intent, GameEvent event) {
        return beginWithId(intent, event, false, null, null, null, false,
            net.methanium.veiled.game.history.action.ActionExecutionId.create(), session.phase(),
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(session.player(intent.actorId())));
    }

    public AbilityResolution execute(AbilityIntent intent, GameEvent event,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        return begin(intent, event, executionId).finishBlocking();
    }

    public ExactWork<AbilityResolution> begin(AbilityIntent intent, GameEvent event,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        return beginWithId(intent, event, false, null, null, null, false, executionId, session.phase(),
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(session.player(intent.actorId())));
    }

    public AbilityResolution executePending(AbilityIntent intent) {
        var ability = session.findAbility(session.player(intent.actorId()), intent.abilityInstanceId());
        if (ability.definition().actionWindow() == net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NIGHT) {
            if (!session.actions().admitted(intent)) return failed(ability, intent);
            return executeLocked(session.actions().captured(intent));
        }
        return executeInternal(intent, null, true);
    }

    public AbilityResolution executeLocked(LockedNightAction action) {
        return beginLocked(action).finishBlocking();
    }

    public ExactWork<AbilityResolution> beginLocked(LockedNightAction action) {
        if (!session.nightDeferrals().valid(action) || action.resolveRound() > session.round()) return ExactWork.completed(lockedFailure(action));
        if (action.selection() == null && action.event() == null && action.selectedRound() == session.round()
                && action.ability().definition().actionWindow() == net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NIGHT)
            return ExactWork.completed(lockedFailure(action));
        if (action.selection() != null && !session.actions().admitted(action))
            return ExactWork.completed(lockedFailure(action));
        return beginWithId(action.intent(), action.event(), true, action.ability(), action.selectedRound(), action.selectionSpec(), false,
            action.executionId(), action.event() == null ? net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION
                : net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION, action.ownerLife());
    }

    private AbilityResolution lockedFailure(LockedNightAction action) {
        var result = failed(action.ability(), action.intent());
        return new AbilityResolution(result.ability(), result.intent(), result.effects(), false, action.selectedRound(),
            action.event() == null ? net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION
                : net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION, action.executionId());
    }

    public AbilityResolution executeAcquired(java.util.UUID owner, AbilityInstance capability,
            net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target, GameEvent event) {
        return executeInternal(new AbilityIntent(owner, capability.instanceId(), target), event, false,
            capability, null, null, true);
    }
    public AbilityResolution executeAcquired(java.util.UUID owner, AbilityInstance capability,
            net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target, GameEvent event,
            net.methanium.veiled.game.history.action.ActionExecutionId execution) {
        return beginAcquired(owner, capability, target, event, execution).finishBlocking();
    }

    public ExactWork<AbilityResolution> beginAcquired(java.util.UUID owner, AbilityInstance capability,
            net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target, GameEvent event,
            net.methanium.veiled.game.history.action.ActionExecutionId execution) {
        return beginAcquired(owner, capability, target, event, execution, session.factContext());
    }

    public ExactWork<AbilityResolution> beginAcquired(java.util.UUID owner, AbilityInstance capability,
            net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target, GameEvent event,
            net.methanium.veiled.game.history.action.ActionExecutionId execution,
            net.methanium.veiled.game.history.FactContext selectedAt) {
        return beginWithId(new AbilityIntent(owner, capability.instanceId(), target), event, false,
            capability, selectedAt.round(), null, true, execution, selectedAt.phase(),
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(session.player(owner)));
    }

    public boolean canTrigger(GamePlayer actor, AbilityInstance ability, GameEvent event) {
        if (ability.nature() == net.methanium.veiled.game.mechanics.ability.definition.AbilityNature.APPARENT) return false;
        if (!net.methanium.veiled.game.content.role.synergy.RoleCapabilities.teamAllows(actor, ability)) return false;
        if (net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments.replacedNightAttack(session, actor, ability)) return false;
        AbilityDefinition definition = ability.definition();
        if (!ownerMayResolve(actor, definition, event, false) || !ability.hasUses()) return false;
        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, actor, ability, event))) return false;
        return !session.suppressions().blocked(actor, ability)
            && (!session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
                || definition.actionWindow() == net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NONE);
    }

    private AbilityResolution executeInternal(AbilityIntent intent, GameEvent event, boolean pending) {
        return executeInternal(intent, event, pending, null, null, null);
    }

    private AbilityResolution executeInternal(AbilityIntent intent, GameEvent event, boolean pending,
            AbilityInstance lockedAbility, Integer selectedRound, TargetSpec selectionSpec) {
        return executeInternal(intent, event, pending, lockedAbility, selectedRound, selectionSpec, false);
    }

    private AbilityResolution executeInternal(AbilityIntent intent, GameEvent event, boolean pending,
            AbilityInstance lockedAbility, Integer selectedRound, TargetSpec selectionSpec, boolean acquired) {
        return executeWithId(intent, event, pending, lockedAbility, selectedRound, selectionSpec, acquired,
            net.methanium.veiled.game.history.action.ActionExecutionId.create(), session.phase(),
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(session.player(intent.actorId())));
    }

    private AbilityResolution executeWithId(AbilityIntent intent, GameEvent event, boolean pending,
            AbilityInstance lockedAbility, Integer selectedRound, TargetSpec selectionSpec, boolean acquired,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId, net.methanium.veiled.game.session.state.MatchPhase selectedPhase,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife) {
        return beginWithId(intent, event, pending, lockedAbility, selectedRound, selectionSpec, acquired,
            executionId, selectedPhase, ownerLife).finishBlocking();
    }

    private ExactWork<AbilityResolution> beginWithId(AbilityIntent intent, GameEvent event, boolean pending,
            AbilityInstance lockedAbility, Integer selectedRound, TargetSpec selectionSpec, boolean acquired,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId, MatchPhase selectedPhase,
            LifeBoundary ownerLife) {
        var selectedAbility = lockedAbility == null ? session.findAbility(session.player(intent.actorId()), intent.abilityInstanceId()) : lockedAbility;
        int round = selectedRound == null ? session.round() : selectedRound;
        var executions = session.actionExecutions();
        executions.begin(executionId, intent.actorId(), selectedAbility.instanceId(), selectedAbility.definition().id(), round, selectedPhase);
        return beginEffect(intent, event, pending, lockedAbility, selectedRound, selectionSpec, acquired, executionId, ownerLife)
            .map(result -> {
                var selected = new AbilityResolution(result.ability(), result.intent(), result.effects(), result.successful(),
                    round, selectedPhase, executionId, selectedAbility.instanceId(), selectedAbility.definition().id());
                executions.evaluated(selected, session.factContext());
                return selected;
            });
    }

    private ExactWork<AbilityResolution> beginEffect(AbilityIntent intent, GameEvent event, boolean pending,
            AbilityInstance lockedAbility, Integer selectedRound, TargetSpec selectionSpec, boolean acquired,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId, LifeBoundary ownerLife) {
        GamePlayer actor = session.player(intent.actorId());
        AbilityInstance ability = lockedAbility == null ? session.findAbility(actor, intent.abilityInstanceId()) : lockedAbility;
        if (ability.nature() == net.methanium.veiled.game.mechanics.ability.definition.AbilityNature.APPARENT)
            return ExactWork.completed(new AbilityResolution(ability, intent, new ResolutionAccumulator(), true));
        AbilityDefinition definition = ability.definition();

        boolean paidAtSelection = definition.consumptionTiming() == ConsumptionTiming.ON_SELECTION
            || definition.consumptionTiming() == ConsumptionTiming.ON_LOCK;
        if (!acquired && !net.methanium.veiled.game.content.role.synergy.RoleCapabilities.teamAllows(actor, ability)) return ExactWork.completed(failed(ability, intent));
        if (!acquired && (!ownerMayResolve(actor, definition, event, pending) || (!paidAtSelection && !ability.hasUses()))) {
            return ExactWork.completed(failed(ability, intent));
        }

        if (!acquired && selectedRound == null && !definition.availabilityRule().available(new AbilityAvailabilityContext(session, actor, ability, event))) {
            return ExactWork.completed(failed(ability, intent));
        }

        if (!acquired && (session.selectedRoles().suppress(actor, ability) || session.suppressions().blocked(actor, ability)
                || session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
                    && definition.actionWindow() != net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NONE)) {
            consumeAttemptIfNeeded(ability);
            ResolutionAccumulator output = new ResolutionAccumulator();
            output.notice(new PlayerNoticeEffect(actor.id(), "feedback.veiled.action.interfered"));
            return ExactWork.completed(new AbilityResolution(ability, intent, output, false));
        }

        if (!acquired && definition.targetValidationPolicy() == TargetValidationPolicy.SELECTION_AND_RESOLUTION
                && !(selectionSpec == null ? validTarget(actor, ability, intent.target())
                    : AbilityTargetValidator.validAtResolution(session, actor, ability, selectionSpec, intent.target(),
                        selectedRound == null ? session.round() : selectedRound))) {
            consumeAttemptIfNeeded(ability);
            return ExactWork.completed(failed(ability, intent));
        }

        var originalSelection = intent.target();
        consumeAttemptIfNeeded(ability);
        AbilityInstance originalAbility = ability;
        AbilityIntent originalIntent = intent;
        var mutation = acquired ? new ActionMutationCatalogue.Mutation(ability, intent.target(), event)
            : ActionMutationCatalogue.mutate(session, actor, ability, intent.target(), event,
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
            return ExactWork.completed(new AbilityResolution(ability, intent, new ResolutionAccumulator(), true));
        }
        if (!acquired && ability == originalAbility) intent = session.selectedRoles().rewrite(intent, ability, selectedRound == null ? session.round() : selectedRound, selectionSpec);
        ResolutionAccumulator output = new ResolutionAccumulator();
        if (ability != originalAbility) output.causalFact(new ActionMutationCatalogue.MutationFact(actor.id(),
            originalAbility.definition().id(), originalIntent.target(), definition.id(), intent.target()));
        if (unreliableInformation) {
            java.util.Set<net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause> causes = new java.util.LinkedHashSet<>();
            if (dud) causes.add(net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause.DUD_ABILITY);
            if (poisoned) causes.add(net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause.POISONED);
            if (devoured) causes.add(net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause.DEVOURED);
            output.forceUnreliableInformation(causes);
        }
        ResolutionContext context = new ResolutionContext(session, ability, event, intent.actorId(), unreliableInformation,
            selectedRound == null ? session.round() : selectedRound, originalSelection, executionId, ownerLife);
        context.setStageMemory(stageMemory);
        var completion = new EvaluationCompletion(originalAbility, ability, intent, acquired, context, output, stageMemory != null);
        return definition.effect().begin(context, intent, output).then(success -> completeEffect(completion, success));
    }

    private record EvaluationCompletion(AbilityInstance originalAbility, AbilityInstance ability, AbilityIntent intent,
            boolean acquired, ResolutionContext context, ResolutionAccumulator output, boolean staged) {}

    private ExactWork<AbilityResolution> completeEffect(EvaluationCompletion evaluation, boolean success) {
        var ability = evaluation.ability();
        var definition = ability.definition();
        var intent = evaluation.intent();
        var output = evaluation.output();
        var originalAbility = evaluation.originalAbility();
        var context = evaluation.context();

        if (success) validateProducedLethals(definition, output);
        if (success && evaluation.staged()) for (var effect : output.roleMemoryEffects()) {
            var memory = context.roleMemory(effect.target());
            switch (effect) {
                case RoleMemoryEffect.Set<?> set -> advanceMemory(memory, set);
                case RoleMemoryEffect.Remove remove -> memory.remove(remove.key());
            }
        }
        if (!evaluation.acquired()) session.selectedRoles().finishRewrite(originalAbility.instanceId(), success, output);
        output.registrationTrace(java.util.stream.Stream.concat(output.registrationTrace().stream(),
            context.registration().trace().stream()).distinct().toList());
        if (!success && output.hasGameplayEffects()) {
            session.audit("discarded_failed_ability_effects", definition.id() + ":" + ability.instanceId());
        }

        ExactWork<Void> domains = ExactWork.completed(null);
        if (success && definition.dysfunctionPolicy() == DysfunctionPolicy.UNRELIABLE_INFORMATION) {
            if (output.hasUnsafeMechanicalEffects()) {
                throw new IllegalStateException("Unreliable information ability " + definition.id()
                    + " produced an unsafe mechanical effect");
            }
            if (output.observations().stream().anyMatch(request ->
                    request.modificationPolicy() == net.methanium.veiled.game.knowledge.information.delivery.InformationModificationPolicy.FIXED)) {
                throw new IllegalStateException("Unreliable information ability " + definition.id()
                    + " produced a FIXED observation");
            }
            for (var request : output.observations()) {
                if (request.modificationPolicy() != net.methanium.veiled.game.knowledge.information.delivery.InformationModificationPolicy.MODIFIABLE) {
                    throw new IllegalStateException("Unreliable information ability " + definition.id()
                        + " produced a non-modifiable observation");
                }
            }
            domains = output.beginObservationDomains(session);
        }

        return domains.map(ignored -> {
            if (success && originalAbility.definition().consumptionTiming() == ConsumptionTiming.ON_SUCCESS) {
                originalAbility.consume();
            }
            session.audit("ability_resolution", intent.abilityInstanceId() + ":" + success);
            return new AbilityResolution(ability, intent, output, success);
        });
    }

    private void validateProducedLethals(AbilityDefinition definition, ResolutionAccumulator effects) {
        var content = session.content();
        if (!content.abilities().containsKey("coroner_info") || content.abilities().get(definition.id()) != definition) return;

        var declaration = content.publicLethalDeclarations().get(definition.id());
        var productions = declaration == null ? java.util.Set.of(Production.NONE) : declaration.productions();
        if (!effects.lethalAttempts().isEmpty() && !productions.contains(Production.DIRECT))
            throw new IllegalStateException("Undeclared direct lethal effect: " + definition.id());
        if (!productions.contains(Production.SCHEDULED) && (!effects.scheduledLethals().isEmpty()
                || effects.causalFacts().stream().anyMatch(fact ->
                    fact instanceof net.methanium.veiled.game.content.core.roles.state.HostageOrders.HostageOrder
                        || fact instanceof net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.Retaliation)))
            throw new IllegalStateException("Undeclared scheduled lethal effect: " + definition.id());
        if (!effects.executions().isEmpty() && !productions.contains(Production.EXECUTION))
            throw new IllegalStateException("Undeclared execution effect: " + definition.id());
    }

    private boolean validTarget(GamePlayer actor, AbilityInstance ability, net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target) {
        TargetSpec spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
        return AbilityTargetValidator.valid(session, actor, ability, spec, target);
    }

    private <T> void advanceMemory(net.methanium.veiled.game.knowledge.memory.RuntimeMemory memory, RoleMemoryEffect.Set<T> effect) {
        memory.set(effect.key(), effect.value());
    }

    private void consumeAttemptIfNeeded(AbilityInstance ability) {
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_RESOLUTION_ATTEMPT) {
            ability.consume();
        }
    }

    private boolean ownerMayResolve(GamePlayer actor, AbilityDefinition definition, GameEvent event, boolean pending) {
        if (pending && !actor.alive()) {
            return definition.pendingDeathPolicy() == net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy.RESOLVE_AFTER_DEATH;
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
        var effects = new ResolutionAccumulator();
        effects.invalidate();
        return new AbilityResolution(ability, intent, effects, false);
    }
}
