package net.methanium.veiled.game.mechanics.action.night;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;


import net.methanium.veiled.game.mechanics.action.ActionEngine;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityUseValidator;

import net.methanium.veiled.game.mechanics.action.intent.ActionOutcome;
import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.intent.NightChoice;
import net.methanium.veiled.game.mechanics.action.intent.NightSelection;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.target.TargetFeasibility;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.history.action.NightTargetCommitmentRecord;
import net.methanium.veiled.game.knowledge.information.lunatic.DecisionOrigin;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class NightDecisionCoordinator implements NightAdmissionState {
    private final GameSession session;
    private final AbilityUseValidator validator;
    private final AbilityExecutor executor;
    private final NightInputWindow input = new NightInputWindow();
    private final NightCompletion completion;
    private final NightTargetFeasibility targets;
    private final NightAdmission admission = new NightAdmission();
    private long selectionSequence;
    private boolean inputsFrozen;
    private UUID selectionWindowId = UUID.randomUUID();
    public UUID selectionWindowId() { return selectionWindowId; }
    private List<LockedNightAction> lockedSnapshot;
    public boolean inputsFrozen() { return inputsFrozen; }
    public boolean admitted(LockedNightAction action) {
        return admission.contains(action);
    }
    public boolean admitted(AbilityIntent intent) {
        var selection = input.selection(intent.abilityInstanceId());
        return admission.contains(selection, intent);
    }
    public LockedNightAction captured(AbilityIntent intent) {
        var selection = input.selection(intent.abilityInstanceId());
        if (!admitted(intent))
            throw new IllegalArgumentException("Night action was not admitted");
        return admission.captured(selection);
    }
    private final net.methanium.veiled.game.mechanics.action.ActionSubmissionService submissions;
    private final Set<UUID> finalizedPlayers = new HashSet<>();

    private void decisionChanged(GamePlayer player, AbilityInstance ability,
            DecisionOrigin origin, boolean locked) {
        var state = nightDecisionState(player, ability);
        var target = selectedTarget(player.id(), ability.instanceId());
        var previous = input.accepted(ability.instanceId());
        if (locked && previous != null) origin = previous.origin();
        var next = new NightInputWindow.Accepted(state, target, origin);
        input.accept(ability.instanceId(), next);
        if (!locked && (previous == null || previous.state() != state || !java.util.Objects.equals(previous.target(), target)))
            session.nightResponses().contentChanged(player.id());
        session.lunaticObservations().accepted(player, ability, state, target, locked, origin);
        session.views().publish(player.id());
    }

    public NightDecisionCoordinator(GameSession session, AbilityExecutor executor) {
        this.session = session;
        this.targets = new NightTargetFeasibility(session);
        this.completion = new NightCompletion(session, this::peekNightDecisionState);
        this.validator = new AbilityUseValidator(session, this);
        this.executor = executor;
        this.submissions = new net.methanium.veiled.game.mechanics.action.ActionSubmissionService(session, executor);
    }

    public ActionOutcome select(UUID playerId, UUID abilityInstanceId, AbilityTarget target) {
        return select(playerId, abilityInstanceId, target, DecisionOrigin.PLAYER,
            () -> session.adminDecisionProvenance().playerEdited(playerId, abilityInstanceId));
    }

    private ActionOutcome select(UUID playerId, UUID abilityInstanceId, AbilityTarget target,
            DecisionOrigin origin, Runnable beforeCommit) {
        var owned = ownedAbility(playerId, abilityInstanceId);
        var player = owned.player();
        var ability = owned.ability();
        validator.validateUse(player, ability, target, editingPaidNightSelection(ability));
        beforeCommit.run();
        input.cancelAutomaticPass(abilityInstanceId);

        if (ability.definition().actionWindow() == ActionWindow.NIGHT) {
            input.choose(abilityInstanceId, new NightChoice.Selected(target));
            captureSelection(player, ability, target);
            decisionChanged(player, ability, origin, false);
            return ActionOutcome.ACTOR_ONLY;
        }

        if (ability.definition().resolutionTiming() == ResolutionTiming.IMMEDIATE) {
            return submissions.executeImmediate(player, ability, target, origin);
        }

        input.choose(abilityInstanceId, new NightChoice.Selected(target));
        session.audit("ability_selection", playerId + ":" + abilityInstanceId + ":" + target);
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
                && input.reserve(abilityInstanceId)) {
            ability.consume();
        }
        decisionChanged(player, ability, origin, false);
        return ActionOutcome.ACTOR_ONLY;
    }

    private void recordDirectNightTargets(GamePlayer actor, AbilityInstance ability, AbilityTarget target) {
        session.selectedRoles().locked(actor, ability, target);
        if (ability.definition().trigger() != AbilityTrigger.ACTIVE_NIGHT || target == null) return;
        List<UUID> targets = target.explicitPlayers();
        if (targets.isEmpty()) return;

        session.ledger().causalFact(session.factContext(), new NightTargetCommitmentRecord(
            session.round(), actor.id(), ability.definition().id(), actor.effectiveTeam(), targets));
    }

    public LockedNightAction commitContinuationSelection(GamePlayer player, AbilityInstance ability, AbilityTarget target, UUID promptId) {
        captureSelection(player, ability, target);
        var selection = input.selection(ability.instanceId());
        if (!selection.eligible(session)) throw new IllegalStateException("Continuation not eligible for admission");
        var action = selection.lock(session);
        session.adminDecisionProvenance().execution(player.id(), promptId, action.executionId());
        admission.register(selection, action);
        input.choose(ability.instanceId(), new NightChoice.Selected(target));
        commit(action);
        return action;
    }

    private void recordSelectedNightDecision(GamePlayer player, AbilityInstance ability, AbilityTarget target,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        session.adminDecisionProvenance().execution(player.id(), ability.instanceId(), executionId);
        session.ledger().abilityDecision(session.factContext(), new net.methanium.veiled.game.history.action.AbilityDecisionRecord(
            player.id(), ability.instanceId(), ability.definition().id(),
            net.methanium.veiled.game.history.action.AbilityDecisionRecord.DecisionKind.SELECTED, target, ability.definition().trigger(), executionId));
        recordDirectNightTargets(player, ability, target);
        net.methanium.veiled.game.content.core.abilities.policy.GoonRecruitment.locked(session, player.id(), ability.instanceId(),
            ability.definition().id(), ability.definition().trigger(), target);
    }

    public Map<UUID, AbilityIntent> lockAllAndSnapshot() {
        if (!session.choices().pending().isEmpty()) throw new IllegalStateException("Deferred choices must settle before admission");
        if (inputsFrozen && lockedSnapshot == null) lockedSnapshot = admission.admitted();
        if (lockedSnapshot == null) {
            if (!allNightDecisionsResolved()) {
                throw new IllegalStateException("Cannot lock night with unresolved decisions");
            }
            lockedSnapshot = admit(freeze());
        }
        decisionCommit.commit(session, this);
        return lockedSnapshot.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
            value -> value.ability().instanceId(), LockedNightAction::intent));
    }

    private NightPreparation.DecisionCommit decisionCommit = new NightPreparation.DecisionCommit(List.of());

    public NightPreparation.Commitment commitment() { return decisionCommit; }

    private void freezePassedDecisions() {
        var passes = new java.util.ArrayList<NightPreparation.PassedDecision>();
        for (var player : session.players()) for (var ability : player.abilities()) {
            if (!(input.choice(ability.instanceId()) instanceof NightChoice.Passed)) continue;
            passes.add(new NightPreparation.PassedDecision(
                new net.methanium.veiled.game.history.action.AbilityDecisionRecord(player.id(), ability.instanceId(), ability.definition().id(),
                    net.methanium.veiled.game.history.action.AbilityDecisionRecord.DecisionKind.PASSED, null,
                    ability.definition().trigger(), net.methanium.veiled.game.history.action.ActionExecutionId.create()), session.round()));
        }
        decisionCommit = new NightPreparation.DecisionCommit(passes);
    }

    private void captureSelection(GamePlayer player, AbilityInstance ability, AbilityTarget target) {
        UUID id = UUID.nameUUIDFromBytes((session.matchId() + ":selection:" + selectionSequence++)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        input.select(ability.instanceId(), new NightSelection(id,
            new AbilityIntent(player.id(), ability.instanceId(), target), ability, session.round(),
            player.roleGeneration(), player.lifeRevision(), ability.definition().effectiveTargetSpec(
                new TargetSpecContext(session, player, ability))));
    }

    public List<NightSelection> freeze() {
        if (!inputsFrozen) freezePassedDecisions();
        inputsFrozen = true;
        targets.clear();
        finalizedPlayers.addAll(session.players().stream().map(GamePlayer::id).toList());
        return input.selections().stream().filter(value -> input.choice(value.ability().instanceId()) instanceof NightChoice.Selected)
            .sorted(java.util.Comparator.comparingInt((NightSelection value) -> session.player(value.intent().actorId()).seatIndex())
                .thenComparing(value -> value.ability().definition().id())).toList();
    }

    public List<LockedNightAction> admit(List<NightSelection> frozen) {
        var admitted = admission.admit(session, frozen);
        decisionCommit.admit(admitted);
        return admitted;
    }

    public void commit(LockedNightAction action) {
        if (!admitted(action)) throw new IllegalStateException("Action not admitted");
        if (!admission.commitOnce(action)) return;
        var ability = action.ability();
        var player = session.player(action.actor());
        var target = action.intent().target();
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
                || ability.definition().consumptionTiming() == ConsumptionTiming.ON_LOCK) ability.consume();
        recordSelectedNightDecision(player, ability, target, action.executionId());
        net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments.locked(session, action);
        if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.AbilityChoice(player.id(), ability.definition().id(), target)));
        recordPublicAction(player, ability, target);
        session.apparentRoles().committed(player, ability, NightDecisionState.SELECTED, target);
        decisionChanged(player, ability, DecisionOrigin.PLAYER, true);
        if (ability.definition().resolutionTiming() == ResolutionTiming.IMMEDIATE) {
            session.resolution().enqueueChoiceEvaluation(executor.beginLocked(action).map(List::of),
                () -> input.complete(ability.instanceId(), target));
        }
    }

    public void beginNight() {
        selectionWindowId = UUID.randomUUID();
        targets.clear();
        session.adminDecisionProvenance().beginNight();
        lockedSnapshot = null;
        decisionCommit = new NightPreparation.DecisionCommit(List.of());
        inputsFrozen = false;
        input.clearSelections();
        admission.reset();
        session.choices().openBoundary();
        session.selectedRoles().expireGrants();
        session.nightResponses().clear();
        session.lunaticObservations().beginNight();
        session.apparentRoles().beginNight();
        input.clear();
        finalizedPlayers.clear();
        tickAutoPass();
        session.audit("night_start", Long.toString(session.currentTick()));
    }

    public boolean manualSelectionAvailable(GamePlayer player, AbilityInstance ability) {
        if (!ownsAbility(player, ability.instanceId())
                || !validator.manualSelectionAvailable(player, ability, editingPaidNightSelection(ability))) return false;
        return ability.definition().actionWindow() != ActionWindow.NIGHT
            || peekNightDecisionState(player, ability) == NightDecisionState.SELECTED
            || targetFeasibility(player, ability) == TargetFeasibility.State.YES;
    }

    private boolean editingPaidNightSelection(AbilityInstance ability) {
        return input.choice(ability.instanceId()) instanceof NightChoice.Selected
            && input.reserved(ability.instanceId())
            && ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
            && ability.definition().actionWindow() == ActionWindow.NIGHT;
    }

    public net.methanium.veiled.game.mechanics.action.query.ActionDecisionSnapshot decisionSnapshot(
            GamePlayer player, AbilityInstance ability) {
        boolean stale = staleSelection(player, ability);
        var state = stateForChoice(player, ability, stale ? null : input.choice(ability.instanceId()));
        var target = stale ? null : selectedTarget(player.id(), ability.instanceId());
        boolean locked = ability.definition().actionWindow() == net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NIGHT
            && nightSelectionLocked(player.id());
        return new net.methanium.veiled.game.mechanics.action.query.ActionDecisionSnapshot(
            ability.instanceId(), selectionWindowId(), state, java.util.Optional.ofNullable(target), locked);
    }

    public NightDecisionState peekNightDecisionState(GamePlayer player, AbilityInstance ability) {
        boolean stale = staleSelection(player, ability);
        NightChoice choice = stale ? null : input.choice(ability.instanceId());
        return stateForChoice(player, ability, choice);
    }

    public net.methanium.veiled.game.participant.admin.AdminResult selectNightIfMissing(UUID playerId, UUID instanceId,
            AbilityTarget target, Runnable beforeCommit) {
        var player = session.player(playerId);
        var ability = editableAdminNight(player, instanceId);
        if (peekNightDecisionState(player, ability) != NightDecisionState.UNRESOLVED)
            return net.methanium.veiled.game.participant.admin.AdminResult.unchanged("already_answered");
        select(playerId, instanceId, target, DecisionOrigin.FORCED, beforeCommit);
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("night_selected");
    }

    private AbilityInstance editableAdminNight(GamePlayer player, UUID id) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION || inputsFrozen || nightSelectionLocked(player.id()))
            throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        var ability = session.findAbility(player, id);
        if (ability.definition().actionWindow() != ActionWindow.NIGHT) throw new GameRuleException("ABILITY_HAS_NO_NIGHT_DECISION");
        return ability;
    }

    public net.methanium.veiled.game.participant.admin.AdminResult passNightIfMissing(UUID playerId, UUID id,
            boolean allowRequired, Runnable beforeCommit) {
        var player = session.player(playerId);
        var ability = editableAdminNight(player, id);
        if (peekNightDecisionState(player, ability) != NightDecisionState.UNRESOLVED)
            return net.methanium.veiled.game.participant.admin.AdminResult.unchanged("already_answered");
        if (!allowRequired && ability.definition().choiceRequirement() == ChoiceRequirement.REQUIRED)
            return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
                net.methanium.veiled.game.participant.admin.AdminResult.Code.UNAVAILABLE, "recovery_not_configured");
        beforeCommit.run();
        refundSelection(ability);
        input.clearSelection(id);
        input.choose(id, new NightChoice.Passed());
        input.cancelAutomaticPass(id);
        decisionChanged(player, ability, DecisionOrigin.FORCED, false);
        session.audit("night_force_skip", playerId + ":" + ability.definition().id());
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("night_passed");
    }

    public int autoPassSecondsRemaining(UUID abilityInstanceId) {
        Long deadline = input.deadline(abilityInstanceId);
        return deadline == null ? 0 : (int) Math.max(0, (deadline - session.currentTick() + 19) / 20);
    }

    public void tickAutoPass() {
        targets.advance();
        for (GamePlayer player : session.players()) {
            boolean changed = false;
            for (AbilityInstance ability : player.abilities()) {
                UUID id = ability.instanceId();
                if (ability.definition().automaticPassPolicy() == net.methanium.veiled.game.mechanics.ability.definition.AutomaticPassPolicy.DISABLED || input.automaticPassCancelled(id)
                        || nightDecisionState(player, ability) != NightDecisionState.UNRESOLVED) {
                    changed |= input.removeDeadline(id);
                    continue;
                }
                Long deadline = input.deadline(id);
                if (deadline == null) {
                    input.deadline(id, session.currentTick() + 400);
                    changed = true;
                } else if (session.currentTick() >= deadline) {
                    passNightAbility(player.id(), id);
                    changed = true;
                } else if ((deadline - session.currentTick()) % 20 == 0) {
                    changed = true;
                }
            }
            if (changed) session.views().publish(player.id());
        }
    }

    public AbilityTarget selectedTarget(UUID actor, UUID abilityInstanceId) {
        GamePlayer player = session.findPlayer(actor);
        if (player == null || !ownsAbility(player, abilityInstanceId)) return null;
        if (input.choice(abilityInstanceId) instanceof NightChoice.Selected selected) return selected.target();
        return input.completed(abilityInstanceId);
    }

    private boolean ownsAbility(GamePlayer player, UUID abilityInstanceId) {
        return player.abilities().stream().anyMatch(ability -> ability.instanceId().equals(abilityInstanceId));
    }

    public boolean selectionLocked(UUID player) {
        return nightSelectionLocked(player);
    }

    public boolean immediateSelectionCompleted(UUID abilityInstanceId) {
        return input.isCompleted(abilityInstanceId);
    }

    public boolean nightSelectionLocked(UUID player) {
        return finalizedPlayers.contains(player);
    }

    // Concealed rebasing does not repeat commitments, consumption, or selection triggers.
    public void installApparentDecision(GamePlayer player, AbilityInstance ability, NightDecisionState state, AbilityTarget target) {
        if (ability.nature() != AbilityNature.APPARENT) throw new IllegalArgumentException("Not apparent");
        switch (state) {
            case SELECTED -> input.choose(ability.instanceId(), new NightChoice.Selected(java.util.Objects.requireNonNull(target)));
            case PASSED -> input.choose(ability.instanceId(), new NightChoice.Passed());
            default -> input.clearChoice(ability.instanceId());
        }
        input.accept(ability.instanceId(), new NightInputWindow.Accepted(state, target, DecisionOrigin.CONVERSION));
        if (state == NightDecisionState.SELECTED) captureSelection(player, ability, target);
    }

    public NightDecisionState nightDecisionState(GamePlayer player, AbilityInstance ability) {
        return peekNightDecisionState(player, ability);
    }

    public void reconcilePlayer(GamePlayer player) {
        if (inputsFrozen || nightSelectionLocked(player.id())) return;
        for (var ability : List.copyOf(player.abilities())) {
            if (staleSelection(player, ability)) invalidateAbility(ability.instanceId());
        }
    }

    private boolean staleSelection(GamePlayer player, AbilityInstance ability) {
        var selection = input.selection(ability.instanceId());
        return !inputsFrozen && selection != null && (selection.lifeRevision() != player.lifeRevision()
            || selection.roleGeneration() != player.roleGeneration());
    }

    private NightDecisionState stateForChoice(GamePlayer player, AbilityInstance ability, NightChoice choice) {
        if (choice instanceof NightChoice.Selected || input.isCompleted(ability.instanceId()))
            return NightDecisionState.SELECTED;
        if (choice instanceof NightChoice.Passed) return NightDecisionState.PASSED;
        if (!nightDecisionApplies(player, ability) && !input.reserved(ability.instanceId()))
            return NightDecisionState.NOT_APPLICABLE;
        return NightDecisionState.UNRESOLVED;
    }

    public boolean nightComplete(GamePlayer player) { return completion.complete(player); }
    public boolean allNightDecisionsResolved() { return completion.allComplete(); }
    public boolean nightReady(UUID playerId) { return completion.complete(session.player(playerId)); }
    public boolean allNightPlayersReady() { return completion.allComplete(); }
    public List<AbilityInstance> unresolvedRequiredNightAbilities(GamePlayer player) {
        return completion.unresolved(player, ChoiceRequirement.REQUIRED);
    }
    public List<AbilityInstance> unresolvedOptionalNightAbilities(GamePlayer player) {
        return completion.unresolved(player, ChoiceRequirement.OPTIONAL);
    }
    public List<ActionEngine.NightBlocker> nightBlockers() { return completion.blockers(); }

    public void passNightAbility(UUID playerId, UUID abilityInstanceId) {
        AbilityInstance ability = editableNightAbility(playerId, abilityInstanceId);
        if (ability.definition().choiceRequirement() == ChoiceRequirement.REQUIRED) {
            throw new GameRuleException("ABILITY_REQUIRES_CHOICE");
        }
        session.adminDecisionProvenance().playerEdited(playerId, abilityInstanceId);
        refundSelection(ability);
        input.choose(abilityInstanceId, new NightChoice.Passed());
        playerDecisionChanged(playerId, ability, abilityInstanceId);
        session.audit("night_pass", playerId + ":" + ability.definition().id());
    }

    public void clearNightDecision(UUID playerId, UUID abilityInstanceId) {
        AbilityInstance ability = editableNightAbility(playerId, abilityInstanceId);
        session.adminDecisionProvenance().playerEdited(playerId, abilityInstanceId);
        refundSelection(ability);
        input.clearChoice(abilityInstanceId);
        playerDecisionChanged(playerId, ability, abilityInstanceId);
        session.audit("night_decision_clear", playerId + ":" + abilityInstanceId);
    }

    private void playerDecisionChanged(UUID playerId, AbilityInstance ability, UUID abilityInstanceId) {
        decisionChanged(session.player(playerId), ability, DecisionOrigin.PLAYER, false);
        input.cancelAutomaticPass(abilityInstanceId);
    }

    private record OwnedAbility(GamePlayer player, AbilityInstance ability) {}

    private OwnedAbility ownedAbility(UUID playerId, UUID abilityInstanceId) {
        OwnedAbility owned;
        try {
            var player = session.player(playerId);
            owned = new OwnedAbility(player, session.findAbility(player, abilityInstanceId));
        } catch (IllegalArgumentException exception) {
            throw new GameRuleException("ABILITY_NOT_OWNED");
        }
        reconcilePlayer(owned.player());
        return owned;
    }

    private AbilityInstance editableNightAbility(UUID playerId, UUID abilityInstanceId) {
        if (inputsFrozen) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        if (session.phase() != MatchPhase.NIGHT_SELECTION) {
            throw new GameRuleException("NOT_NIGHT");
        }
        if (nightSelectionLocked(playerId)) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        var owned = ownedAbility(playerId, abilityInstanceId);
        var ability = owned.ability();
        if (input.isCompleted(abilityInstanceId)) {
            throw new GameRuleException("NIGHT_ACTION_ALREADY_USED");
        }
        if (!nightDecisionApplies(owned.player(), ability) && input.choice(abilityInstanceId) == null) {
            throw new GameRuleException("ABILITY_HAS_NO_NIGHT_DECISION");
        }
        return ability;
    }

    public int forceResolveNightDecisions() {
        int forced = 0;
        for (GamePlayer player : session.players()) {
            forced += forceResolveNightDecisions(player.id());
        }
        return forced;
    }

    public int forceResolveNightDecisions(UUID playerId) {
        GamePlayer player = session.player(playerId);
        int forced = 0;
        for (AbilityInstance ability : player.abilities()) {
            if (nightDecisionState(player, ability) != NightDecisionState.UNRESOLVED) continue;
            input.choose(ability.instanceId(), new NightChoice.Passed());
            decisionChanged(player, ability, DecisionOrigin.FORCED, false);
            session.audit("night_force_skip", player.id() + ":" + ability.definition().id());
            forced++;
        }
        return forced;
    }

    private void refundSelection(AbilityInstance ability) {
        if (input.release(ability.instanceId())) ability.refundOneUse();
    }

    public void invalidateAbility(UUID abilityInstanceId) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) return;
        for (GamePlayer player : session.players()) {
            if (nightSelectionLocked(player.id())) continue;
            for (AbilityInstance ability : player.abilities()) {
                if (ability.instanceId().equals(abilityInstanceId)) {
                    session.adminDecisionProvenance().playerEdited(player.id(), abilityInstanceId);
                    refundSelection(ability);
                    input.clearChoice(abilityInstanceId);
                    input.clearSelection(abilityInstanceId);
                    decisionChanged(player, ability, DecisionOrigin.FORCED, false);
                    return;
                }
            }
        }
    }

    private boolean nightDecisionApplies(GamePlayer player, AbilityInstance ability) {
        if (ability.nature() != AbilityNature.APPARENT
                && !net.methanium.veiled.game.content.role.synergy.RoleCapabilities.teamAllows(player, ability)) return false;
        if (!session.selectedRoles().grantAvailable(ability)) return false;
        if (net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments.replacedNightAttack(session, player, ability)) return false;
        if (session.phase() != MatchPhase.NIGHT_SELECTION) return false;
        AbilityDefinition definition = ability.definition();
        if (definition.actionWindow() != net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NIGHT) return false;
        if (!ability.hasUses()) return false;
        if (!AbilityUseValidator.lifePolicyAllows(player, definition.ownerLifePolicy())) return false;
        if (session.statuses().hasFlag(player, StatusFlag.BLOCK_ACTIVE_ABILITIES)) return false;
        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null))) return false;
        return targetFeasibility(player, ability) != TargetFeasibility.State.NO;
    }

    private TargetFeasibility.State targetFeasibility(GamePlayer player, AbilityInstance ability) {
        var definition = ability.definition();
        if (definition.choiceRequirement() != ChoiceRequirement.REQUIRED) return TargetFeasibility.State.YES;
        return targets.status(player, ability, definition.effectiveTargetSpec(new TargetSpecContext(session, player, ability)));
    }

    private void recordPublicAction(GamePlayer actor, AbilityInstance ability, AbilityTarget target) {
        if (ability.definition().actionVisibility() == net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility.PUBLIC) {
            session.ledger().publicAction(session.factContext(), new PublicActionRecord(session.round(), session.currentTick(), actor.id(),
                ability.definition().id(), target));
        }
    }
}
