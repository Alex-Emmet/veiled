package net.methanium.veiled.game.mechanics.choice;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.session.state.*;


import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.mechanics.prompt.PromptAnswer;
import net.methanium.veiled.game.mechanics.prompt.PromptRoute;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutContext;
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
        private final Checkpoint finalCheckpoint;
        private final PromptTimeoutPolicy fallbackPolicy;
        private final Set<UUID> dependencies;
        private final UUID simultaneousGroup;
        private final OutcomeRelevance outcomeRelevance;
        private final AbilityTarget contingency;
        private final net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt.SourceRole sourceRole;
        private State state = State.OPEN;
        private PromptAnswer answer;
        private boolean fallbackSelected;
        private AbilityResolution result;
        private String failure;

        private Obligation(PendingAbilityPrompt input, AbilityInstance capability, boolean triggerEligible,
                RolePolicy rolePolicy, Checkpoint finalCheckpoint, PromptTimeoutPolicy fallbackPolicy,
                Set<UUID> dependencies, UUID simultaneousGroup, OutcomeRelevance outcomeRelevance, AbilityTarget contingency,
                net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt.SourceRole sourceRole) {
            this.input = input;
            this.capability = capability.lockedCopy();
            this.triggerEligible = triggerEligible;
            this.rolePolicy = rolePolicy;
            this.finalCheckpoint = finalCheckpoint;
            this.fallbackPolicy = fallbackPolicy;
            this.dependencies = Set.copyOf(dependencies);
            this.simultaneousGroup = simultaneousGroup;
            this.outcomeRelevance = outcomeRelevance;
            this.contingency = contingency;
            this.sourceRole = sourceRole;
        }

        public UUID id() { return input.promptId(); }
        public UUID owner() { return input.player(); }
        public PendingAbilityPrompt input() { return input; }
        public AbilityInstance capability() { return capability; }
        public State state() { return state; }
        public PromptAnswer answer() { return answer; }
        public AbilityResolution result() { return result; }
        public String failure() { return failure; }
        public boolean fallbackSelected() { return fallbackSelected; }
        public boolean triggerEligible() { return triggerEligible; }
        public RolePolicy rolePolicy() { return rolePolicy; }
        public Checkpoint finalCheckpoint() { return finalCheckpoint; }
        public PromptTimeoutPolicy fallbackPolicy() { return fallbackPolicy; }
        public Set<UUID> dependencies() { return dependencies; }
        public UUID simultaneousGroup() { return simultaneousGroup; }
        public OutcomeRelevance outcomeRelevance() { return outcomeRelevance; }
        public AbilityTarget contingency() { return contingency; }
        public net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt.SourceRole sourceRole() { return sourceRole; }
    }

    private final GameSession session;
    private final Map<UUID, Obligation> obligations = new LinkedHashMap<>();
    private long sequence;
    private boolean boundaryClosed;
    private final List<WinClaim> claims = new ArrayList<>();
    private record ContingencyKey(UUID owner, UUID capability) {}
    private final Map<ContingencyKey, AbilityTarget> contingencies = new LinkedHashMap<>();

    public void saveContingency(UUID owner, UUID capability, AbilityTarget target) {
        var actor = session.player(owner);
        var ability = session.findAbility(actor, capability);
        var spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
        if (boundaryClosed || !AbilityTargetValidator.valid(session, actor, ability, spec, target))
            throw new GameRuleException("INVALID_TARGET");
        contingencies.put(new ContingencyKey(owner, capability), target);
    }

    public DeferredChoiceService(GameSession session) { this.session = session; }
    public List<Obligation> obligations() { return List.copyOf(obligations.values()); }
    public List<Obligation> pending() {
        return obligations.values().stream().filter(value -> value.state != State.RESOLVED).toList();
    }
    public boolean contains(UUID id) { return obligations.containsKey(id); }
    public boolean boundaryClosed() { return boundaryClosed; }
    public void openBoundary() { boundaryClosed = false; }
    public List<WinClaim> claims() { return List.copyOf(claims); }
    public boolean holdsOutcome() {
        return pending().stream().anyMatch(value -> value.outcomeRelevance == OutcomeRelevance.CAN_CHANGE_OUTCOME);
    }

    public Obligation acquire(UUID owner, AbilityInstance capability, GameEvent event, TargetSpec targets,
            RolePolicy rolePolicy, Checkpoint checkpoint, PromptTimeoutPolicy fallback,
            Set<UUID> dependencies, UUID simultaneousGroup, OutcomeRelevance outcomeRelevance) {
        if (!capability.hasUses()) throw new IllegalStateException("Choice capability has no uses remaining");
        if (!obligations.keySet().containsAll(dependencies)) throw new IllegalArgumentException("Unknown choice dependency");
        if (simultaneousGroup != null && obligations.values().stream().anyMatch(value ->
                simultaneousGroup.equals(value.simultaneousGroup)
                    && (value.state == State.RESOLVING || value.state == State.RESOLVED || dependencies.contains(value.id()))))
            throw new IllegalArgumentException("Invalid simultaneous choice group");
        UUID id = UUID.nameUUIDFromBytes((session.matchId() + ":choice:" + sequence++).getBytes(StandardCharsets.UTF_8));
        var input = new PendingAbilityPrompt(id, owner, capability.instanceId(), event, targets,
            PromptVisibility.PRIVATE, Long.MAX_VALUE, session.player(owner).roleGeneration(), PromptRoute.TRIGGER_NOW);
        var actor = session.player(owner);
        var role = actor.role().definition();
        var obligation = new Obligation(input, capability, true, rolePolicy, checkpoint, fallback, dependencies, simultaneousGroup,
            outcomeRelevance, contingencies.get(new ContingencyKey(owner, capability.instanceId())),
            new net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt.SourceRole(role.id(), actor.effectiveTeam(), role.archetype()));
        obligations.put(id, obligation);
        capability.consume();
        requestSettlement();
        return obligation;
    }

    public void confirm(UUID owner, UUID id, AbilityTarget target) {
        confirm(owner, id, target, () -> session.adminDecisionProvenance().playerEdited(owner, id));
    }

    private void confirm(UUID owner, UUID id, AbilityTarget target, Runnable beforeCommit) {
        requireHealthyResolution();
        var choice = requireOwnedChoice(owner, id);
        if (choice.state != State.OPEN) throw new GameRuleException("PROMPT_ALREADY_ANSWERED");
        if (boundaryClosed || session.phase() == net.methanium.veiled.game.session.state.MatchPhase.GAME_END)
            throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        if (choice.rolePolicy == RolePolicy.REQUIRE_ORIGINAL_ROLE
                && session.player(owner).roleGeneration() != choice.input.ownerRoleGeneration())
            throw new GameRuleException("UNKNOWN_PROMPT");
        if (!AbilityTargetValidator.valid(session, session.player(owner), choice.capability, choice.input.targetSpec(), target))
            throw new GameRuleException("INVALID_TARGET");
        beforeCommit.run();
        choice.answer = new PromptAnswer.Target(target);
        choice.state = State.READY;
        requestSettlement();
    }

    public void requestSettlement() { session.resolution().requestSettlement(); }
    public net.methanium.veiled.game.participant.admin.AdminResult confirmIfMissing(UUID owner, UUID id,
            AbilityTarget target, Runnable beforeCommit) {
        var choice = requireOwnedChoice(owner, id);
        if (choice.state != State.OPEN) return net.methanium.veiled.game.participant.admin.AdminResult.unchanged("already_answered");
        confirm(owner, id, target, beforeCommit);
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("deferred_answered");
    }

    public net.methanium.veiled.game.participant.admin.AdminResult recoverIfMissing(UUID owner, UUID id, Runnable beforeCommit) {
        var choice = requireOwnedChoice(owner, id);
        if (choice.state != State.OPEN) return net.methanium.veiled.game.participant.admin.AdminResult.unchanged("already_answered");
        requireHealthyResolution();
        if (boundaryClosed || session.phase() == net.methanium.veiled.game.session.state.MatchPhase.GAME_END)
            throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        if (choice.rolePolicy == RolePolicy.REQUIRE_ORIGINAL_ROLE
                && session.player(owner).roleGeneration() != choice.input.ownerRoleGeneration())
            throw new GameRuleException("STALE_ADMIN_DECISION");
        beforeCommit.run();
        var answer = fallbackAnswer(choice);
        if (answer.isEmpty()) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.UNAVAILABLE, "recovery_not_configured");
        choice.answer = answer.get();
        choice.fallbackSelected = true;
        choice.state = State.READY;
        requestSettlement();
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("deferred_recovered");
    }

    private Obligation requireOwnedChoice(UUID owner, UUID id) {
        var choice = obligations.get(id);
        if (choice == null) throw new GameRuleException("UNKNOWN_PROMPT");
        if (!choice.owner().equals(owner)) throw new GameRuleException("PROMPT_NOT_OWNED");
        return choice;
    }

    private void requireHealthyResolution() {
        if (session.resolution().evaluating()) throw new GameRuleException("RESOLUTION_PENDING");
        if (session.resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED)
            throw new GameRuleException("RESOLUTION_FAILED");
    }

    private java.util.Optional<PromptAnswer> fallbackAnswer(Obligation choice) {
        if (choice.contingency != null && AbilityTargetValidator.valid(session, session.player(choice.owner()),
                choice.capability, choice.input.targetSpec(), choice.contingency))
            return java.util.Optional.of(new PromptAnswer.Target(choice.contingency));
        return choice.fallbackPolicy.resolve(new PromptTimeoutContext(session, choice.input,
            session.player(choice.owner()), choice.capability, true));
    }
    public void closeBoundary() { boundaryClosed = true; requestSettlement(); }
    public void failed(String reason) {
        obligations.values().stream().filter(value -> value.state == State.RESOLVING).forEach(value -> value.failure = reason);
    }

    /** Called only by the coordinator after automatic work has drained. */
    public boolean drain(AbilityExecutor executor) {
        for (var choice : obligations.values()) {
            if (choice.state != State.RESOLVED && choice.state != State.RESOLVING
                    && choice.rolePolicy == RolePolicy.REQUIRE_ORIGINAL_ROLE
                    && session.player(choice.owner()).roleGeneration() != choice.input.ownerRoleGeneration()) {
                choice.answer = new PromptAnswer.Skipped();
                choice.state = State.READY;
            }
            if (choice.state == State.OPEN && boundaryClosed) {
                try {
                    choice.answer = fallbackAnswer(choice).orElseThrow(
                                () -> new IllegalStateException("Due choice has no automatic fallback: " + choice.id()));
                } catch (RuntimeException exception) {
                    choice.failure = exception.toString();
                    throw exception;
                }
                choice.fallbackSelected = true;
                choice.state = State.READY;
            }
        }
        var ready = obligations.values().stream().filter(this::ready).toList();
        if (ready.isEmpty()) return false;
        var first = ready.getFirst();
        var group = first.simultaneousGroup == null ? List.of(first) : ready.stream()
            .filter(value -> first.simultaneousGroup.equals(value.simultaneousGroup)).toList();
        group.forEach(value -> value.state = State.RESOLVING);
        if (first.input.trigger() instanceof GameEvent.PlayerDied death)
            session.resolution().carryLogicalPhase(death.death().logicalPhase());
        var results = new ArrayList<AbilityResolution>();
        try {
            for (var choice : group) {
                if (choice.answer instanceof PromptAnswer.Target target) {
                    var execution = net.methanium.veiled.game.history.action.ActionExecutionId.create();
                    session.adminDecisionProvenance().execution(choice.owner(), choice.id(), execution);
                    choice.result = executor.executeAcquired(choice.owner(), choice.capability, target.value(), choice.input.trigger(), execution);
                    choice.result.effects().captureSourceRole(choice.owner(), choice.sourceRole);
                    results.add(choice.result);
                }
            }
            session.resolution().enqueueChoiceResolutions(results, () -> {
                for (var choice : group) {
                    if (choice.result != null && choice.result.successful()) {
                        choice.result.effects().causalFacts().stream().filter(WinClaim.class::isInstance)
                            .map(WinClaim.class::cast).forEach(claims::add);
                        if (choice.capability.definition().actionVisibility() == ActionVisibility.PUBLIC)
                            session.ledger().publicAction(session.factContext(), new PublicActionRecord(session.round(),
                                session.currentTick(), choice.owner(), choice.capability.definition().id(), choice.result.intent().target()));
                    }
                    choice.state = State.RESOLVED;
                }
            });
        } catch (RuntimeException exception) {
            group.forEach(value -> value.failure = exception.toString());
            throw exception;
        }
        return true;
    }

    private boolean ready(Obligation choice) {
        if (choice.state != State.READY || choice.failure != null) return false;
        if (!(choice.answer instanceof PromptAnswer.Skipped)
                && choice.finalCheckpoint == Checkpoint.NIGHT_PREPARATION && !boundaryClosed) return false;
        if (choice.dependencies.stream().anyMatch(id -> obligations.get(id).state != State.RESOLVED)) return false;
        if (!(choice.answer instanceof PromptAnswer.Skipped) && choice.rolePolicy == RolePolicy.REQUIRE_ORIGINAL_ROLE
                && session.player(choice.owner()).roleGeneration() != choice.input.ownerRoleGeneration()) return false;
        return choice.simultaneousGroup == null || obligations.values().stream()
            .filter(value -> choice.simultaneousGroup.equals(value.simultaneousGroup))
            .allMatch(value -> value.state == State.READY && value.failure == null
                && (value.answer instanceof PromptAnswer.Skipped || value.finalCheckpoint == Checkpoint.CASCADE || boundaryClosed) && value.dependencies.stream()
                .allMatch(id -> obligations.get(id).state == State.RESOLVED));
    }
}
