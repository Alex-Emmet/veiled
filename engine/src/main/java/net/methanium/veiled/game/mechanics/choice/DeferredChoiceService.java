package net.methanium.veiled.game.mechanics.choice;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.ActionResolutionStatus;
import net.methanium.veiled.game.history.action.ChoiceInputOrigin;
import net.methanium.veiled.game.history.action.ChoiceInputWindowChanged;
import net.methanium.veiled.game.history.action.DeferredChoiceCommitted;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathEventId;
import net.methanium.veiled.game.participant.admin.AdminResult;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.mechanics.prompt.PromptAnswer;
import net.methanium.veiled.game.mechanics.prompt.PromptRoute;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutContext;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicy;
import net.methanium.veiled.game.mechanics.win.model.WinClaim;
import net.methanium.veiled.game.session.error.GameRuleException;

/** Acquired capabilities are match state, not another layer of blocking prompts. */
public final class DeferredChoiceService {
    public enum State { OPEN, READY, RESOLVING, RESOLVED }
    public enum RolePolicy { RETAIN_ACQUIRED, REQUIRE_ORIGINAL_ROLE }
    public enum Checkpoint { CASCADE, NIGHT_PREPARATION }
    public enum OutcomeRelevance { INFORMATION_ONLY, CAN_CHANGE_OUTCOME }

    public static final class Obligation {
        private final PendingAbilityPrompt input;
        private final AbilityInstance capability;
        private final boolean triggerEligible;
        private final RolePolicy rolePolicy;
        private final ChoiceEffectDue effectDue;
        private final ChoiceResponseWindow responseWindow;
        private final PromptTimeoutPolicy fallbackPolicy;
        private final Set<UUID> dependencies;
        private final UUID simultaneousGroup;
        private final OutcomeRelevance outcomeRelevance;
        private final AbilityTarget contingency;
        private final net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt.SourceRole sourceRole;
        private State state = State.OPEN;
        private PromptAnswer answer;
        private RecordedFact<DeferredChoiceCommitted> commitment;
        private boolean inputUnlocked;
        private boolean revealAtMorning;
        private boolean published;
        private AbilityResolution result;
        private String failure;

        private Obligation(PendingAbilityPrompt input, AbilityInstance capability, boolean triggerEligible,
                RolePolicy rolePolicy, ChoiceTiming timing, PromptTimeoutPolicy fallbackPolicy,
                Set<UUID> dependencies, UUID simultaneousGroup, OutcomeRelevance outcomeRelevance, AbilityTarget contingency,
                net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt.SourceRole sourceRole) {
            this.input = input;
            this.capability = capability.lockedCopy();
            this.triggerEligible = triggerEligible;
            this.rolePolicy = rolePolicy;
            this.effectDue = timing.effectDue();
            this.responseWindow = new ChoiceResponseWindow(timing.inputClose());
            inputUnlocked = timing.inputClose() instanceof ChoiceInputClose.AtBoundary;
            this.fallbackPolicy = fallbackPolicy;
            this.dependencies = Set.copyOf(dependencies);
            this.simultaneousGroup = simultaneousGroup;
            this.outcomeRelevance = outcomeRelevance;
            this.contingency = contingency;
            this.sourceRole = sourceRole;
        }

        public UUID id() { return input.promptId(); }
        public UUID owner() { return input.player(); }
        public PendingAbilityPrompt input() {
            return responseWindow.close() instanceof ChoiceInputClose.AtDeadline deadline
                ? input.withTimeoutTick(deadline.tick()) : input;
        }
        public AbilityInstance capability() { return capability; }
        public State state() { return state; }
        public PromptAnswer answer() { return answer; }
        public AbilityResolution result() { return result; }
        public String failure() { return failure; }
        public boolean fallbackSelected() { return commitment != null && commitment.value().recoveryReason() != null; }
        public boolean triggerEligible() { return triggerEligible; }
        public RolePolicy rolePolicy() { return rolePolicy; }
        public ChoiceTiming timing() { return new ChoiceTiming(responseWindow.close(), effectDue); }
        public PromptTimeoutPolicy fallbackPolicy() { return fallbackPolicy; }
        public Set<UUID> dependencies() { return dependencies; }
        public UUID simultaneousGroup() { return simultaneousGroup; }
        public OutcomeRelevance outcomeRelevance() { return outcomeRelevance; }
        public AbilityTarget contingency() { return contingency; }
        public net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt.SourceRole sourceRole() { return sourceRole; }
    }

    private final GameSession session;
    private final Map<UUID, Obligation> obligations = new LinkedHashMap<>();
    private final Map<UUID, Obligation> activeCascadeInputs = new LinkedHashMap<>();
    private boolean synchronizedInputUnavailable;
    private final Set<ChoiceBoundaryId> closedBoundaries = new HashSet<>();
    private final Map<DeathChoice, Obligation> acquiredDeaths = new LinkedHashMap<>();
    private ChoiceBoundaryId boundary = new ChoiceBoundaryId(UUID.randomUUID());
    private final List<WinClaim> claims = new ArrayList<>();
    private record ContingencyKey(UUID owner, UUID capability, ChoiceBoundaryId boundary) {}
    private record DeathChoice(DeathEventId death, UUID capability) {}
    private final Map<ContingencyKey, AbilityTarget> contingencies = new LinkedHashMap<>();

    public void saveContingency(UUID owner, UUID capability, AbilityTarget target) {
        var actor = session.player(owner);
        var ability = session.findAbility(actor, capability);
        var spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
        if (closedBoundaries.contains(boundary) || !AbilityTargetValidator.valid(session, actor, ability, spec, target))
            throw new GameRuleException("INVALID_TARGET");
        contingencies.put(new ContingencyKey(owner, capability, boundary), target);
    }

    public DeferredChoiceService(GameSession session) { this.session = session; }
    public List<Obligation> obligations() { return List.copyOf(obligations.values()); }
    public List<Obligation> pending() {
        return obligations.values().stream().filter(value -> value.state != State.RESOLVED).toList();
    }
    public Obligation pending(UUID id) {
        var choice = obligations.get(id);
        return choice == null || choice.state() == State.RESOLVED ? null : choice;
    }

    public boolean contains(UUID id) { return obligations.containsKey(id); }
    public boolean settlesOnTick(UUID id) {
        return obligations.get(id).effectDue instanceof ChoiceEffectDue.InCascade;
    }
    public ChoiceBoundaryId preparationBoundary() { return boundary; }

    public void openBoundary() {
        if (!closedBoundaries.contains(boundary)) return;
        boundary = new ChoiceBoundaryId(UUID.randomUUID());
        contingencies.clear();
    }

    public void closeBoundary() { closeBoundary(boundary); }

    public void closeBoundary(ChoiceBoundaryId id) {
        if (!boundary.equals(id)) throw new IllegalStateException("Stale choice boundary");
        if (closedBoundaries.add(id)) requestSettlement();
    }

    public boolean pendingAtBoundary(ChoiceBoundaryId id) {
        return obligations.values().stream().anyMatch(choice -> choice.state != State.RESOLVED
            && choice.effectDue instanceof ChoiceEffectDue.AtBoundary due && due.boundary().equals(id));
    }

    public List<WinClaim> claims() { return List.copyOf(claims); }
    public boolean holdsOutcome() {
        return obligations.values().stream().anyMatch(choice -> choice.state != State.RESOLVED
            && choice.outcomeRelevance == OutcomeRelevance.CAN_CHANGE_OUTCOME);
    }

    public Obligation acquire(UUID owner, AbilityInstance capability, GameEvent event, TargetSpec targets,
            RolePolicy rolePolicy, Checkpoint checkpoint, PromptTimeoutPolicy fallback,
            Set<UUID> dependencies, UUID simultaneousGroup, OutcomeRelevance outcomeRelevance) {
        DeathChoice deathKey = event instanceof GameEvent.PlayerDied death && death.death().eventId() != null
            ? new DeathChoice(death.death().eventId(), capability.instanceId()) : null;
        if (deathKey != null && acquiredDeaths.containsKey(deathKey)) return acquiredDeaths.get(deathKey);
        if (!capability.hasUses()) throw new IllegalStateException("Choice capability has no uses remaining");
        if (!obligations.keySet().containsAll(dependencies)) throw new IllegalArgumentException("Unknown choice dependency");
        if (simultaneousGroup != null && obligations.values().stream().anyMatch(value ->
                simultaneousGroup.equals(value.simultaneousGroup)
                    && (value.state == State.RESOLVING || value.state == State.RESOLVED || dependencies.contains(value.id()))))
            throw new IllegalArgumentException("Invalid simultaneous choice group");

        requestSettlement();
        boolean lateNight = session.phase() == MatchPhase.NIGHT_RESOLUTION;
        boolean cascading = lateNight || closedBoundaries.contains(boundary);
        UUID id = UUID.randomUUID();
        ChoiceTiming timing = cascading
            ? new ChoiceTiming(lateNight ? new ChoiceInputClose.UntilAnswered()
                : new ChoiceInputClose.WhenOpened(new ChoiceBoundaryId(id), session.config().triggeredPromptTimeoutTicks()),
                new ChoiceEffectDue.InCascade(session.resolution().cascade()))
            : new ChoiceTiming(new ChoiceInputClose.AtBoundary(boundary), checkpoint == Checkpoint.NIGHT_PREPARATION
                ? new ChoiceEffectDue.AtBoundary(boundary) : new ChoiceEffectDue.OnAcceptance());
        var actor = session.player(owner);
        var input = new PendingAbilityPrompt(id, owner, capability.instanceId(), event, targets,
            PromptVisibility.PRIVATE, Long.MAX_VALUE, actor.roleGeneration(), PromptRoute.TRIGGER_NOW);
        var role = actor.role().definition();
        var obligation = new Obligation(input, capability, true, rolePolicy, timing, fallback, dependencies, simultaneousGroup,
            outcomeRelevance, contingencies.get(new ContingencyKey(owner, capability.instanceId(), boundary)),
            new net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt.SourceRole(role.id(), actor.effectiveTeam(), role.archetype()));
        if (deathKey != null) {
            acquiredDeaths.put(deathKey, obligation);
            obligation.revealAtMorning = session.presentation().publiclyAlive(owner) && !actor.alive();
            if (obligation.inputUnlocked) session.discloseDeathToOwner(owner, deathKey.death());
        }
        obligations.put(id, obligation);
        capability.consume();
        return obligation;
    }

    public boolean visibleTo(UUID viewer, UUID id) {
        var choice = obligations.get(id);
        return choice != null && choice.state != State.RESOLVED && choice.owner().equals(viewer)
            && choice.inputUnlocked && roleCurrent(choice) && session.phase() != MatchPhase.GAME_END;
    }

    public boolean canAnswer(UUID owner, UUID id, long tick) {
        var choice = obligations.get(id);
        return visibleTo(owner, id) && choice.state == State.OPEN && !inputClosed(choice, tick)
            && !session.paused() && session.resolution().acceptsPromptInput();
    }

    private boolean inputClosed(Obligation choice, long tick) {
        return switch (choice.responseWindow.close()) {
            case ChoiceInputClose.AtBoundary window -> closedBoundaries.contains(window.boundary());
            case ChoiceInputClose.UntilAnswered ignored -> !choice.inputUnlocked;
            case ChoiceInputClose.WhenOpened ignored -> true;
            case ChoiceInputClose.AtDeadline ignored -> choice.responseWindow.remainingAt(tick) == 0;
        };
    }

    public void confirm(UUID owner, UUID id, AbilityTarget target) {
        confirm(owner, id, target, ChoiceInputOrigin.PLAYER, () -> session.adminDecisionProvenance().playerEdited(owner, id));
    }

    private void confirm(UUID owner, UUID id, AbilityTarget target, ChoiceInputOrigin origin, Runnable beforeCommit) {
        session.resolution().requirePromptInput();
        var choice = requireOwnedChoice(owner, id);
        if (choice.state != State.OPEN) throw new GameRuleException("PROMPT_ALREADY_ANSWERED");
        if (!roleCurrent(choice)) throw new GameRuleException("UNKNOWN_PROMPT");
        if (!canAnswer(owner, id, session.currentTick())) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        if (!AbilityTargetValidator.valid(session, session.player(owner), choice.capability, choice.input.targetSpec(), target))
            throw new GameRuleException("INVALID_TARGET");
        beforeCommit.run();
        commitAnswer(choice, new PromptAnswer.Target(target), origin, null);
        requestSettlement();
    }

    public void requestSettlement() { session.resolution().requestSettlement(); }

    public AdminResult confirmIfMissing(UUID owner, UUID id, AbilityTarget target, Runnable beforeCommit) {
        var choice = requireOwnedChoice(owner, id);
        if (choice.state != State.OPEN) return AdminResult.unchanged("already_answered");
        confirm(owner, id, target, ChoiceInputOrigin.ADMINISTRATOR, beforeCommit);
        return AdminResult.applied("deferred_answered");
    }

    public AdminResult recoverIfMissing(UUID owner, UUID id, Runnable beforeCommit) {
        var choice = requireOwnedChoice(owner, id);
        if (choice.state != State.OPEN) return AdminResult.unchanged("already_answered");
        session.resolution().requirePromptInput();
        if (!roleCurrent(choice)) throw new GameRuleException("STALE_ADMIN_DECISION");
        if (!canAnswer(owner, id, session.currentTick())) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        var answer = fallbackAnswer(choice, ChoiceRecoveryReason.ADMINISTRATOR);
        if (answer.isEmpty()) return AdminResult.rejected(AdminResult.Code.UNAVAILABLE, "recovery_not_configured");
        beforeCommit.run();
        commitAnswer(choice, answer.get(), ChoiceInputOrigin.RECOVERY, ChoiceRecoveryReason.ADMINISTRATOR);
        requestSettlement();
        return AdminResult.applied("deferred_recovered");
    }

    private Obligation requireOwnedChoice(UUID owner, UUID id) {
        var choice = obligations.get(id);
        if (choice == null) throw new GameRuleException("UNKNOWN_PROMPT");
        if (!choice.owner().equals(owner)) throw new GameRuleException("PROMPT_NOT_OWNED");
        return choice;
    }

    private boolean roleCurrent(Obligation choice) {
        return choice.rolePolicy == RolePolicy.RETAIN_ACQUIRED
            || session.player(choice.owner()).roleGeneration() == choice.input.ownerRoleGeneration();
    }


    private void commitAnswer(Obligation choice, PromptAnswer answer, ChoiceInputOrigin origin, ChoiceRecoveryReason reason) {
        FactContext selectedAt = session.factContext();
        var execution = ActionExecutionId.create();
        var commitment = new DeferredChoiceCommitted(choice.id(), choice.owner(), choice.capability.instanceId(),
            choice.capability.definition().id(), answer, origin, reason, execution, selectedAt, choice.effectDue);
        choice.commitment = session.ledger().recordFact(selectedAt, commitment);
        choice.answer = answer;
        choice.state = State.READY;
        activeCascadeInputs.remove(choice.id());
        if (answer instanceof PromptAnswer.Target target && session.journal() != null)
            session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.AbilityChoice(
                choice.owner(), commitment.abilityId(), target.value())));
        if (!choice.revealAtMorning) publishSelection(choice);
    }

    private void publishSelection(Obligation choice) {
        if (choice.published || !(choice.answer instanceof PromptAnswer.Target target)
                || choice.capability.definition().actionVisibility() != ActionVisibility.PUBLIC) return;
        if (!(choice.input.trigger() instanceof GameEvent.PlayerDied) && choice.state != State.RESOLVED) return;
        var selected = choice.commitment.context();
        session.ledger().publicChoiceActionOnce(choice.commitment.id(), session.factContext(), new PublicActionRecord(selected.round(),
            selected.tick(), choice.owner(), choice.capability.definition().id(), target.value()));
        choice.published = true;
    }

    public void revealConcealedSelections() {
        for (var choice : obligations.values()) {
            if (!choice.revealAtMorning) continue;
            publishSelection(choice);
            choice.revealAtMorning = false;
        }
    }

    private Optional<PromptAnswer> fallbackAnswer(Obligation choice, ChoiceRecoveryReason reason) {
        var actor = session.player(choice.owner());
        var targets = choice.input.targetSpec();
        var context = new PromptTimeoutContext(session, choice.input(), actor, choice.capability, reason);
        if (reason == ChoiceRecoveryReason.DISCONNECT && choice.timing().inputClose() instanceof ChoiceInputClose.UntilAnswered)
            return PromptTimeoutPolicies.randomLegalTarget(context);
        if (choice.contingency != null && AbilityTargetValidator.valid(session, actor, choice.capability, targets, choice.contingency))
            return Optional.of(new PromptAnswer.Target(choice.contingency));
        return choice.fallbackPolicy.resolve(context).filter(answer -> !(answer instanceof PromptAnswer.Target target)
            || AbilityTargetValidator.valid(session, actor, choice.capability, targets, target.value()));
    }

    public boolean tick(long tick) {
        synchronizeInputDeadlines(tick);
        if (!session.resolution().acceptsPromptInput()) return false;
        boolean changed = false;
        try {
            for (var choice : List.copyOf(activeCascadeInputs.values())) {
                if (!roleCurrent(choice)) changed |= recover(choice, ChoiceRecoveryReason.ROLE_REPLACED);
                else if (!session.player(choice.owner()).connected()) changed |= recover(choice, ChoiceRecoveryReason.DISCONNECT);
                else if (inputClosed(choice, tick)) changed |= recover(choice, ChoiceRecoveryReason.DEADLINE);
            }
            if (changed) requestSettlement();
            return changed;
        } catch (RuntimeException failure) {
            session.resolution().failEvaluation(failure);
            return false;
        }
    }

    private boolean recover(Obligation choice, ChoiceRecoveryReason reason) {
        try {
            var answer = reason == ChoiceRecoveryReason.ROLE_REPLACED
                ? Optional.<PromptAnswer>of(new PromptAnswer.Skipped()) : fallbackAnswer(choice, reason);
            if (answer.isEmpty()) {
                if (reason == ChoiceRecoveryReason.DISCONNECT) return false;
                throw new IllegalStateException("Due choice has no automatic fallback: " + choice.id());
            }
            commitAnswer(choice, answer.get(), ChoiceInputOrigin.RECOVERY, reason);
            return true;
        } catch (RuntimeException exception) {
            choice.failure = exception.toString();
            throw exception;
        }
    }

    public boolean hasDueCascadeInput(CascadeId cascade) {
        return activeCascadeInputs.values().stream().anyMatch(choice -> inCascade(choice, cascade));
    }

    public boolean hasUnsettledDueEffects(CascadeId cascade) {
        return obligations.values().stream().anyMatch(choice -> choice.state != State.RESOLVED && (inCascade(choice, cascade)
            || choice.effectDue instanceof ChoiceEffectDue.AtBoundary value && closedBoundaries.contains(value.boundary())));
    }

    private static boolean inCascade(Obligation choice, CascadeId cascade) {
        return choice.effectDue instanceof ChoiceEffectDue.InCascade due && due.cascade().equals(cascade);
    }

    public void restorePrivateInput(UUID owner) {
        for (var entry : acquiredDeaths.entrySet()) {
            var choice = entry.getValue();
            if (choice.owner().equals(owner) && choice.revealAtMorning && visibleTo(owner, choice.id()))
                session.discloseDeathToOwner(owner, entry.getKey().death());
        }
    }

    public void openCascadeInput(CascadeId cascade, long tick) {
        synchronizeInputDeadlines(tick);
        if (!session.resolution().acceptsPromptInput()) return;
        for (var choice : obligations.values()) {
            if (!inCascade(choice, cascade) || choice.inputUnlocked) continue;
            boolean timed = choice.responseWindow.openAt(tick);
            if (!timed && !(choice.responseWindow.close() instanceof ChoiceInputClose.UntilAnswered))
                throw new IllegalStateException("Cascade input has no opening policy");
            choice.inputUnlocked = true;
            activeCascadeInputs.put(choice.id(), choice);
            if (timed) recordInputWindowChange(choice, ChoiceInputWindowChanged.Transition.OPENED, tick);
            if (choice.input.trigger() instanceof GameEvent.PlayerDied death && death.death().eventId() != null)
                session.discloseDeathToOwner(choice.owner(), death.death().eventId());
            session.views().publish(choice.owner());
        }
    }

    public void synchronizeInputDeadlines(long tick) {
        boolean unavailable = !session.resolution().acceptsPromptInput();
        if (synchronizedInputUnavailable == unavailable) return;
        synchronizedInputUnavailable = unavailable;
        session.views().mutate(() -> {
            for (var prompt : session.prompts().pending()) session.views().publish(prompt.player());
            for (var choice : activeCascadeInputs.values()) {
                if (choice.responseWindow.synchronize(unavailable, tick)) {
                    recordInputWindowChange(choice, unavailable ? ChoiceInputWindowChanged.Transition.SUSPENDED
                        : ChoiceInputWindowChanged.Transition.RESUMED, tick);
                }
                session.views().publish(choice.owner());
            }
        });
    }

    public long responseTicksRemaining(UUID id, long tick) {
        var choice = obligations.get(id);
        if (choice == null) throw new IllegalArgumentException("Unknown choice");
        return choice.responseWindow.remainingAt(tick);
    }

    public boolean responseClockRunning(UUID id) {
        var choice = activeCascadeInputs.get(id);
        return choice != null && choice.responseWindow.close() instanceof ChoiceInputClose.AtDeadline
            && visibleTo(choice.owner(), id) && !choice.responseWindow.suspended()
            && !session.paused() && session.resolution().acceptsPromptInput();
    }

    private void recordInputWindowChange(Obligation choice,
            ChoiceInputWindowChanged.Transition transition, long tick) {
        if (!(choice.responseWindow.close() instanceof ChoiceInputClose.AtDeadline deadline))
            throw new IllegalStateException("Input-window transition requires a deadline");
        var recorded = session.ledger().recordFact(session.factContext(), new ChoiceInputWindowChanged(
            choice.id(), choice.owner(), deadline.window(), transition, deadline.tick(), choice.responseWindow.remainingAt(tick)));
        if (session.journal() != null)
            session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.InputWindowTransition(recorded)));
    }

    public void recordTerminalCancellations() {
        for (var choice : obligations.values()) {
            if (choice.state == State.RESOLVED || choice.commitment == null) continue;
            var commitment = choice.commitment.value();
            if (!session.actionExecutions().canRecordCancellation(commitment.executionId())) continue;
            session.ledger().actionResolution(session.factContext(), new ActionResolutionRecord(commitment.executionId(),
                choice.owner(), choice.capability.instanceId(), commitment.abilityId(), commitment.selectedAt().round(),
                commitment.selectedAt().phase(), ActionResolutionStatus.CANCELLED_AT_MATCH_END, List.of()));
        }
        activeCascadeInputs.clear();
    }

    public void failed(String reason) {
        obligations.values().stream().filter(value -> value.state == State.RESOLVING).forEach(value -> value.failure = reason);
    }

    public boolean drain(AbilityExecutor executor, CascadeId cascade) {
        for (var choice : obligations.values()) {
            if (choice.state != State.OPEN || !choice.inputUnlocked) continue;
            if (!roleCurrent(choice)) recover(choice, ChoiceRecoveryReason.ROLE_REPLACED);
            else if (choice.responseWindow.close() instanceof ChoiceInputClose.AtBoundary && inputClosed(choice, session.currentTick()))
                recover(choice, ChoiceRecoveryReason.BOUNDARY);
        }
        var ready = obligations.values().stream().filter(choice -> ready(choice, cascade)).toList();
        if (ready.isEmpty()) return false;
        var first = ready.getFirst();
        var group = first.simultaneousGroup == null ? List.of(first) : ready.stream()
            .filter(value -> first.simultaneousGroup.equals(value.simultaneousGroup)).toList();
        group.forEach(value -> value.state = State.RESOLVING);
        if (first.input.trigger() instanceof GameEvent.PlayerDied death)
            session.resolution().carryLogicalPhase(death.death().logicalPhase());
        var evaluation = ExactWork.sequence(group, choice -> {
            var commitment = choice.commitment.value();
            session.adminDecisionProvenance().execution(choice.owner(), choice.id(), commitment.executionId());
            if (!(choice.answer instanceof PromptAnswer.Target target) || !roleCurrent(choice)) {
                session.ledger().actionResolution(session.factContext(), new ActionResolutionRecord(commitment.executionId(),
                    choice.owner(), choice.capability.instanceId(), commitment.abilityId(), commitment.selectedAt().round(),
                    commitment.selectedAt().phase(), roleCurrent(choice) ? ActionResolutionStatus.PASSED : ActionResolutionStatus.INVALIDATED, List.of()));
                return ExactWork.completed(null);
            }
            return executor.beginAcquired(choice.owner(), choice.capability, target.value(), choice.input.trigger(),
                commitment.executionId(), commitment.selectedAt()).map(result -> {
                    choice.result = result;
                    result.effects().captureSourceRole(choice.owner(), choice.sourceRole);
                    return result;
                });
        });
        session.resolution().enqueueChoiceEvaluation(evaluation, () -> {
            for (var choice : group) {
                if (choice.result != null) {
                    if (session.journal() != null)
                        session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.AbilityResolved(
                            choice.owner(), choice.capability.definition().id(), choice.result.intent().target(), choice.result.successful())));
                    if (choice.result.successful()) choice.result.effects().causalFacts().stream().filter(WinClaim.class::isInstance)
                        .map(WinClaim.class::cast).forEach(claims::add);
                }
                choice.state = State.RESOLVED;
                session.views().publish(choice.owner());
                if (!choice.revealAtMorning && choice.result != null && choice.result.successful()) publishSelection(choice);
            }
        });
        return true;
    }

    private boolean eligibleForEffect(Obligation choice, CascadeId cascade) {
        return choice.state == State.READY && choice.failure == null && effectDue(choice, cascade)
            && choice.dependencies.stream().allMatch(id -> obligations.get(id).state == State.RESOLVED);
    }

    private boolean effectDue(Obligation choice, CascadeId cascade) {
        return switch (choice.effectDue) {
            case ChoiceEffectDue.OnAcceptance ignored -> true;
            case ChoiceEffectDue.InCascade due -> due.cascade().equals(cascade);
            case ChoiceEffectDue.AtBoundary due -> closedBoundaries.contains(due.boundary());
            case ChoiceEffectDue.AtOccurrence due -> due.occurrence().equals(session.schedule().occurrence());
        };
    }

    private boolean ready(Obligation choice, CascadeId cascade) {
        return eligibleForEffect(choice, cascade) && (choice.simultaneousGroup == null || obligations.values().stream()
            .filter(value -> choice.simultaneousGroup.equals(value.simultaneousGroup)).allMatch(value -> eligibleForEffect(value, cascade)));
    }
}
