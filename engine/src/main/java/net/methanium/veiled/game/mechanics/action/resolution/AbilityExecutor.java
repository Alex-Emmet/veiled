package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.eligibility.ActionCommitmentScope;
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
import net.methanium.veiled.game.mechanics.ability.target.TargetCheckStage;
import net.methanium.veiled.game.mechanics.ability.target.TargetValidationContext;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

public final class AbilityExecutor {
    private final GameSession session;
    private java.util.Map<java.util.UUID, net.methanium.veiled.game.knowledge.memory.RuntimeMemory> stageMemory;

    public static final class EvaluationPass {
        public static final EvaluationPass GAMEPLAY = new EvaluationPass(EvaluationMode.GAMEPLAY, null);

        private final EvaluationMode mode;
        private final ActionCommitmentScope reservations;

        private EvaluationPass(EvaluationMode mode, ActionCommitmentScope reservations) {
            this.mode = mode;
            this.reservations = reservations;
        }

        public EvaluationMode mode() { return mode; }
    }

    public EvaluationPass terminalPass() {
        if (session.outcome() == null) throw new IllegalStateException("Terminal evaluation requires a fixed outcome");
        return new EvaluationPass(EvaluationMode.TERMINAL_INFORMATION, session.actions().commitments().terminalCopy());
    }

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
        return beginInPass(intent, event, EvaluationPass.GAMEPLAY);
    }

    public ExactWork<AbilityResolution> beginInPass(AbilityIntent intent, GameEvent event, EvaluationPass pass) {
        return beginWithId(intent, event, false, null, null, null, false,
            net.methanium.veiled.game.history.action.ActionExecutionId.create(), session.phase(),
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(session.player(intent.actorId())), pass);
    }

    public AbilityResolution execute(AbilityIntent intent, GameEvent event,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        return begin(intent, event, executionId).finishBlocking();
    }

    public ExactWork<AbilityResolution> begin(AbilityIntent intent, GameEvent event,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        return beginWithId(intent, event, false, null, null, null, false, executionId, session.phase(),
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(session.player(intent.actorId())), EvaluationPass.GAMEPLAY);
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
        return beginLocked(action, EvaluationPass.GAMEPLAY);
    }

    public ExactWork<AbilityResolution> beginLocked(LockedNightAction action, EvaluationPass pass) {
        if (!session.nightDeferrals().valid(action) || action.resolveRound() > session.round()) return ExactWork.completed(lockedFailure(action, pass));
        if (action.selection() == null && action.event() == null && action.selectedRound() == session.round()
                && action.ability().definition().actionWindow() == net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NIGHT)
            return ExactWork.completed(lockedFailure(action, pass));
        if (action.selection() != null && !session.actions().admitted(action))
            return ExactWork.completed(lockedFailure(action, pass));
        return beginWithId(action.intent(), action.event(), true, action.ability(), action.selectedRound(), action.selectionSpec(), false,
            action.executionId(), action.event() == null ? net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION
                : net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION, action.ownerLife(), pass);
    }

    private AbilityResolution lockedFailure(LockedNightAction action, EvaluationPass pass) {
        var result = failed(action.ability(), action.intent());
        result.effects().evaluatedIn(pass.mode);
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
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(session.player(owner)), EvaluationPass.GAMEPLAY);
    }

    public boolean canTrigger(GamePlayer actor, AbilityInstance ability, GameEvent event) {
        if (ability.nature() == net.methanium.veiled.game.mechanics.ability.definition.AbilityNature.APPARENT) return false;
        if (!net.methanium.veiled.game.content.role.synergy.RoleCapabilities.teamAllows(actor, ability)) return false;
        if (session.content().ruleContributions().blocksAction(session, actor, ability)) return false;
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
            executionId, selectedPhase, ownerLife, EvaluationPass.GAMEPLAY).finishBlocking();
    }

    private ExactWork<AbilityResolution> beginWithId(AbilityIntent intent, GameEvent event, boolean pending,
            AbilityInstance lockedAbility, Integer selectedRound, TargetSpec selectionSpec, boolean acquired,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId, MatchPhase selectedPhase,
            LifeBoundary ownerLife, EvaluationPass pass) {
        var selectedAbility = lockedAbility == null ? session.findAbility(session.player(intent.actorId()), intent.abilityInstanceId()) : lockedAbility;
        int round = selectedRound == null ? session.round() : selectedRound;
        var executions = session.actionExecutions();
        executions.begin(executionId, intent.actorId(), selectedAbility.instanceId(), selectedAbility.definition().id(), round, selectedPhase);
        return beginEffect(intent, event, pending, lockedAbility, selectedRound, selectionSpec, acquired, executionId, ownerLife, pass)
            .map(result -> {
                result.effects().evaluatedIn(pass.mode);
                var selected = new AbilityResolution(result.ability(), result.intent(), result.effects(), result.successful(),
                    round, selectedPhase, executionId, selectedAbility.instanceId(), selectedAbility.definition().id());
                executions.evaluated(selected, session.factContext());
                return selected;
            });
    }

    private ExactWork<AbilityResolution> beginEffect(AbilityIntent intent, GameEvent event, boolean pending,
            AbilityInstance lockedAbility, Integer selectedRound, TargetSpec selectionSpec, boolean acquired,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId, LifeBoundary ownerLife, EvaluationPass pass) {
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

        var reservations = pass.mode == EvaluationMode.GAMEPLAY ? session.actions().commitments() : pass.reservations;
        if (!acquired && (reservations.suppress(actor, ability) || session.suppressions().blocked(actor, ability)
                || session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
                    && definition.actionWindow() != net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NONE)) {
            consumeIfNeeded(ability, ConsumptionTiming.ON_RESOLUTION_ATTEMPT, pass.mode);
            ResolutionAccumulator output = new ResolutionAccumulator();
            output.notice(new PlayerNoticeEffect(actor.id(), "feedback.veiled.action.interfered"));
            return ExactWork.completed(new AbilityResolution(ability, intent, output, false));
        }

        if (!acquired && !validResolutionTarget(actor, ability, intent, selectedRound, selectionSpec)) {
            consumeIfNeeded(ability, ConsumptionTiming.ON_RESOLUTION_ATTEMPT, pass.mode);
            return ExactWork.completed(failed(ability, intent));
        }

        consumeIfNeeded(ability, ConsumptionTiming.ON_RESOLUTION_ATTEMPT, pass.mode);
        int round = selectedRound == null ? session.round() : selectedRound;
        var start = new EffectStart(actor, ability, intent, acquired, pending, round,
            selectionSpec, executionId, ownerLife, pass.mode, reservations,
            pass.mode == EvaluationMode.GAMEPLAY ? stageMemory : null);
        if (acquired || !ActionMutationCatalogue.mayMutate(session, actor, intent.target()))
            return beginSelectedEffect(start, new ActionMutationCatalogue.Mutation(ability, intent.target(), event));

        var boundary = ActionMutationCatalogue.SearchBoundary.capture(session, actor, ability);
        var mode = ability.executionMode();
        return ActionMutationCatalogue.beginMutation(session, actor, ability, intent.target(), event, round, boundary)
            .then(mutation -> beginRecheckedEffect(start, event, boundary, mode, mutation));
    }

    private ExactWork<AbilityResolution> beginRecheckedEffect(EffectStart start, GameEvent event,
            ActionMutationCatalogue.SearchBoundary boundary, AbilityExecutionMode mode, ActionMutationCatalogue.Mutation mutation) {
        var actor = start.actor();
        var original = start.ability();
        if (mutation == null || !boundary.current(session, actor) || original.executionMode() != mode || !stillAdmitted(start, event))
            return ExactWork.completed(failed(original, start.intent()));

        boolean replaced = mutation.ability() != original;
        return beginValidResolutionTarget(start).then(valid -> valid && replaced
            ? ActionMutationCatalogue.beginStillLegal(session, actor, mutation) : ExactWork.completed(valid)).then(valid -> {
                if (!valid || !boundary.current(session, actor) || original.executionMode() != mode
                        || !stillAdmitted(start, event) || replaced && !ActionMutationCatalogue.stillPermitted(session, actor, mutation))
                    return ExactWork.completed(failed(original, start.intent()));
                return beginSelectedEffect(start, mutation);
            });
    }

    private boolean validResolutionTarget(GamePlayer actor, AbilityInstance ability, AbilityIntent intent,
            Integer selectedRound, TargetSpec selectionSpec) {
        if (ability.definition().targetValidationPolicy() != TargetValidationPolicy.SELECTION_AND_RESOLUTION) return true;
        return selectionSpec == null ? validTarget(actor, ability, intent.target())
            : AbilityTargetValidator.validAtResolution(session, actor, ability, selectionSpec, intent.target(),
                selectedRound == null ? session.round() : selectedRound);
    }

    private ExactWork<Boolean> beginValidResolutionTarget(EffectStart start) {
        var ability = start.ability();
        var definition = ability.definition();
        if (definition.targetValidationPolicy() != TargetValidationPolicy.SELECTION_AND_RESOLUTION) return ExactWork.completed(true);
        var spec = start.selectionSpec();
        var stage = TargetCheckStage.RESOLUTION;
        if (spec == null) {
            spec = definition.effectiveTargetSpec(new TargetSpecContext(session, start.actor(), ability));
            stage = TargetCheckStage.SELECTION;
        }
        var context = new TargetValidationContext(session, start.actor(), ability, spec.lifeView(), stage, start.round());
        return AbilityTargetValidator.beginValidation(context, spec, start.intent().target());
    }

    private boolean stillAdmitted(EffectStart start, GameEvent event) {
        var actor = start.actor();
        var ability = start.ability();
        var definition = ability.definition();
        return ability.nature() == net.methanium.veiled.game.mechanics.ability.definition.AbilityNature.MECHANICAL
            && net.methanium.veiled.game.content.role.synergy.RoleCapabilities.teamAllows(actor, ability)
            && ownerMayResolve(actor, definition, event, start.pending())
            && ActionMutationCatalogue.mayMutate(session, actor, start.intent().target())
            && !session.suppressions().blocked(actor, ability)
            && (!session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
                || definition.actionWindow() == net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NONE);
    }

    private record EffectStart(GamePlayer actor, AbilityInstance ability, AbilityIntent intent,
            boolean acquired, boolean pending, int round, TargetSpec selectionSpec,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId, LifeBoundary life,
            EvaluationMode mode, ActionCommitmentScope reservations, java.util.Map<java.util.UUID, net.methanium.veiled.game.knowledge.memory.RuntimeMemory> stage) {}

    private ExactWork<AbilityResolution> beginSelectedEffect(EffectStart start, ActionMutationCatalogue.Mutation mutation) {
        var actor = start.actor();
        var originalAbility = start.ability();
        var originalIntent = start.intent();
        var ability = mutation.ability();
        var definition = ability.definition();
        var selectedIntent = ability == originalAbility ? originalIntent
            : new AbilityIntent(originalIntent.actorId(), ability.instanceId(), mutation.target());
        var event = mutation.event();
        boolean devoured = session.statuses().hasFlag(actor, StatusFlag.DUD_ABILITIES);
        boolean dud = ability.executionMode() == AbilityExecutionMode.DUD || devoured;
        boolean poisoned = session.statuses().hasFlag(actor, StatusFlag.POISONED);
        boolean unreliableInformation = definition.dysfunctionPolicy() == DysfunctionPolicy.UNRELIABLE_INFORMATION
            && (dud || poisoned);
        if (dud && definition.dysfunctionPolicy() == DysfunctionPolicy.NO_EFFECT) {
            consumeIfNeeded(originalAbility, ConsumptionTiming.ON_SUCCESS, start.mode());
            return ExactWork.completed(new AbilityResolution(ability, selectedIntent, new ResolutionAccumulator(), true));
        }
        ResolutionAccumulator output = new ResolutionAccumulator();
        if (ability != originalAbility) output.causalFact(new ActionMutationCatalogue.MutationFact(actor.id(),
            originalAbility.definition().id(), originalIntent.target(), definition.id(), selectedIntent.target()));
        if (unreliableInformation) {
            java.util.Set<net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause> causes = new java.util.LinkedHashSet<>();
            if (dud) causes.add(net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause.DUD_ABILITY);
            if (poisoned) causes.add(net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause.POISONED);
            if (devoured) causes.add(net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause.DEVOURED);
            output.forceUnreliableInformation(causes);
        }
        ResolutionContext context = new ResolutionContext(session, ability, event, selectedIntent.actorId(), unreliableInformation,
            start.round(), originalIntent.target(), start.executionId(), java.util.Optional.of(start.life()), start.mode());
        context.setStageMemory(start.stage());
        var completion = prepareEvaluation(start, ability, selectedIntent, context, output);
        var rewrite = completion.rewrite();
        if (rewrite == null) return beginAbilityEffect(completion);

        var work = withRewriteReservation(rewrite, output, () -> beginAbilityEffect(completion));
        return new ExactWork.Cancellable<>("Rewritten ability evaluation was cancelled") {
            private boolean finished;

            @Override
            protected boolean advanceActive(ResolutionWorkBudget budget) {
                finished = ExactWork.advanceOrCancel(() -> work.advance(budget), this::cancel);
                return finished;
            }

            @Override
            public AbilityResolution completedValue() { return work.completedValue(); }

            @Override
            protected boolean shouldCancel() { return !finished && !isCancelled(); }

            @Override
            protected void cancelPending() {
                rewrite.finish(false, output);
                work.cancel();
            }
        };
    }

    private EvaluationCompletion prepareEvaluation(EffectStart start, AbilityInstance ability, AbilityIntent selected,
            ResolutionContext context, ResolutionAccumulator output) {
        var prepared = !start.acquired() && ability == start.ability()
            ? start.reservations().prepareRewrite(selected, ability, start.round(), start.selectionSpec()) : null;
        if (prepared != null) {
            var target = withRewriteReservation(prepared, output, () -> {
                var proposed = prepared.target();
                var spec = start.selectionSpec() == null
                    ? ability.definition().effectiveTargetSpec(new TargetSpecContext(session, start.actor(), ability))
                    : start.selectionSpec();
                return AbilityTargetValidator.validAtResolution(session, start.actor(), ability, spec, proposed, start.round())
                    ? proposed : null;
            });
            if (target != null) {
                var intent = new AbilityIntent(selected.actorId(), selected.abilityInstanceId(), target);
                return new EvaluationCompletion(start.ability(), ability, intent, prepared, context, output, start.stage() != null);
            }
            prepared.finish(false, output);
        }
        return new EvaluationCompletion(start.ability(), ability, selected, null, context, output, start.stage() != null);
    }

    private static <T> T withRewriteReservation(ActionCommitmentScope.PreparedRewrite rewrite, ResolutionAccumulator output,
            java.util.function.Supplier<T> operation) {
        try {
            return operation.get();
        } catch (RuntimeException | Error failure) {
            rewrite.finish(false, output);
            throw failure;
        }
    }

    private record EvaluationCompletion(AbilityInstance originalAbility, AbilityInstance ability, AbilityIntent intent,
            ActionCommitmentScope.PreparedRewrite rewrite, ResolutionContext context, ResolutionAccumulator output, boolean staged) {}

    private ExactWork<AbilityResolution> beginAbilityEffect(EvaluationCompletion evaluation) {
        return evaluation.ability().definition().effect().begin(evaluation.context(), evaluation.intent(), evaluation.output())
            .then(success -> completeEffect(evaluation, success));
    }

    private ExactWork<AbilityResolution> completeEffect(EvaluationCompletion evaluation, boolean success) {
        var ability = evaluation.ability();
        var definition = ability.definition();
        var intent = evaluation.intent();
        var output = evaluation.output();
        var originalAbility = evaluation.originalAbility();
        var context = evaluation.context();

        if (success) ProducedLethalValidator.validate(session.content(), definition, output);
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
            if (success && evaluation.staged()) for (var effect : output.roleMemoryEffects()) {
                var memory = context.roleMemory(effect.target());
                switch (effect) {
                    case RoleMemoryEffect.Set<?> set -> advanceMemory(memory, set);
                    case RoleMemoryEffect.Remove remove -> memory.remove(remove.key());
                }
            }
            if (evaluation.rewrite() != null) evaluation.rewrite().finish(success, output);
            if (success) consumeIfNeeded(originalAbility, ConsumptionTiming.ON_SUCCESS, context.evaluationMode());
            session.audit("ability_resolution", intent.abilityInstanceId() + ":" + success);
            return new AbilityResolution(ability, intent, output, success);
        });
    }

    private boolean validTarget(GamePlayer actor, AbilityInstance ability, net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target) {
        TargetSpec spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
        return AbilityTargetValidator.valid(session, actor, ability, spec, target);
    }

    private <T> void advanceMemory(net.methanium.veiled.game.knowledge.memory.RuntimeMemory memory, RoleMemoryEffect.Set<T> effect) {
        memory.set(effect.key(), effect.value());
    }

    private void consumeIfNeeded(AbilityInstance ability, ConsumptionTiming timing, EvaluationMode mode) {
        if (mode == EvaluationMode.GAMEPLAY && ability.definition().consumptionTiming() == timing) {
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
