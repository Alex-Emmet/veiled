package net.methanium.veiled.game.action;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityNature;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ActionWindowRules;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.ResolutionTiming;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.ability.AbilityTargetValidator;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.status.StatusFlag;
import net.methanium.veiled.game.history.PublicActionRecord;
import net.methanium.veiled.game.history.NightTargetCommitmentRecord;
import net.methanium.veiled.game.information.lunatic.DecisionOrigin;
import net.methanium.veiled.server.GameRuleException;

public final class ActionEngine {
    public record NightBlocker(UUID playerId, boolean connected, List<String> unresolvedRequired,
            List<String> unresolvedOptional) {}
    private final GameSession session;
    private final AbilityExecutor executor;
    private final EffectResolver effects;
    private final Map<UUID, NightChoice> nightChoices = new HashMap<>();
    private final Map<UUID, NightSelection> selections = new HashMap<>();
    private final Map<UUID, LockedNightAction> admitted = new HashMap<>();
    private long selectionSequence;
    private boolean inputsFrozen;
    private UUID selectionWindowId = UUID.randomUUID();
    public UUID selectionWindowId() { return selectionWindowId; }
    private List<LockedNightAction> lockedSnapshot;
    private List<LockedNightAction> admittedPackage = List.of();
    private final Set<UUID> committedSelections = new HashSet<>();
    public boolean inputsFrozen() { return inputsFrozen; }
    public boolean admitted(LockedNightAction action) {
        return action.selection() != null && action.equals(admitted.get(action.selection().selectionId()));
    }
    public boolean admitted(AbilityIntent intent) {
        var selection = selections.get(intent.abilityInstanceId());
        return selection != null && selection.intent().equals(intent) && admitted.containsKey(selection.selectionId());
    }
    public LockedNightAction captured(AbilityIntent intent) {
        var selection = selections.get(intent.abilityInstanceId());
        if (!admitted(intent))
            throw new IllegalArgumentException("Night action was not admitted");
        return admitted.get(selection.selectionId());
    }
    private final Map<UUID, AbilityTarget> completedImmediateNightSelections = new HashMap<>();
    private final Set<UUID> finalizedPlayers = new HashSet<>();
    private final Set<UUID> selectionConsumption = new HashSet<>();
    private final Map<UUID, Long> autoPassDeadlines = new HashMap<>();
    private final Set<UUID> autoPassCancelled = new HashSet<>();
    private record Accepted(NightDecisionState state, AbilityTarget target,
            DecisionOrigin origin) {}
    private final Map<UUID, Accepted> accepted = new HashMap<>();

    private void decisionChanged(GamePlayer player, AbilityInstance ability,
            DecisionOrigin origin, boolean locked) {
        var state = nightDecisionState(player, ability);
        var target = selectedTarget(player.id(), ability.instanceId());
        var previous = accepted.get(ability.instanceId());
        if (locked && previous != null) origin = previous.origin();
        var next = new Accepted(state, target, origin);
        accepted.put(ability.instanceId(), next);
        if (!locked && (previous == null || previous.state() != state || !java.util.Objects.equals(previous.target(), target)))
            session.nightResponses().contentChanged(player.id());
        session.lunaticObservations().accepted(player, ability, state, target, locked, origin);
        session.views().publish(player.id());
    }

    public ActionEngine(GameSession session, AbilityExecutor executor, EffectResolver effects) {
        this.session = session;
        this.executor = executor;
        this.effects = effects;
    }

    public ActionOutcome select(UUID playerId, UUID abilityInstanceId, AbilityTarget target) {
        return select(playerId, abilityInstanceId, target, DecisionOrigin.PLAYER,
            () -> session.adminDecisionProvenance().playerEdited(playerId, abilityInstanceId));
    }

    private ActionOutcome select(UUID playerId, UUID abilityInstanceId, AbilityTarget target,
            DecisionOrigin origin, Runnable beforeCommit) {
        GamePlayer player;
        AbilityInstance ability;
        try {
            player = session.player(playerId);
            ability = session.findAbility(player, abilityInstanceId);
        } catch (IllegalArgumentException exception) {
            throw new GameRuleException("ABILITY_NOT_OWNED");
        }
        boolean editing = nightChoices.get(abilityInstanceId) instanceof NightChoice.Selected
            && selectionConsumption.contains(abilityInstanceId)
            && ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
            && ability.definition().actionWindow() == ActionWindow.NIGHT;
        validateUse(player, ability, target, editing);
        beforeCommit.run();
        autoPassDeadlines.remove(abilityInstanceId);
        autoPassCancelled.add(abilityInstanceId);

        if (ability.definition().actionWindow() == ActionWindow.NIGHT) {
            nightChoices.put(abilityInstanceId, new NightChoice.Selected(target));
            captureSelection(player, ability, target);
            decisionChanged(player, ability, origin, false);
            return ActionOutcome.ACTOR_ONLY;
        }

        if (ability.definition().resolutionTiming() == ResolutionTiming.IMMEDIATE) {
            var executionId = net.methanium.veiled.game.history.ActionExecutionId.create();
            if (ability.definition().actionWindow() == ActionWindow.NIGHT) {
                recordSelectedNightDecision(player, ability, target, executionId);
            }
            if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION) {
                ability.consume();
            }
            AbilityResolution result = executor.execute(
                new AbilityIntent(playerId, abilityInstanceId, target), null, executionId);
            session.applyAbilityResolutions(java.util.List.of(result), net.methanium.veiled.game.DeathCause.ABILITY);
            if (session.journal() != null) {
                session.journal().abilityResolved(playerId, ability.definition().id(), target, result.successful());
            }
            if (result.successful() && ability.definition().actionVisibility()
                    == net.methanium.veiled.game.ability.ActionVisibility.PUBLIC) {
                recordPublicAction(player, ability, target);
            }
            if (ability.definition().actionWindow() == ActionWindow.NIGHT) {
                completedImmediateNightSelections.put(ability.instanceId(), target);
                decisionChanged(player, ability, origin, false);
                session.audit("immediate_night_selection", playerId + ":" + ability.definition().id() + ":" + target);
            }
            if (ability.nature() == AbilityNature.APPARENT
                    && ability.definition().id().equals("hostage_kill")) {
                session.apparentRoles().state(player.id()).hostageOrderRound = session.round();
                session.lunaticObservations().accepted(player, ability, NightDecisionState.SELECTED, target, false,
                    origin);
            }
            return result.successful() && ability.definition().actionVisibility()
                == net.methanium.veiled.game.ability.ActionVisibility.PUBLIC ? ActionOutcome.PUBLIC : ActionOutcome.ACTOR_ONLY;
        }

        nightChoices.put(abilityInstanceId, new NightChoice.Selected(target));
        session.audit("ability_selection", playerId + ":" + abilityInstanceId + ":" + target);
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
                && selectionConsumption.add(abilityInstanceId)) {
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

    LockedNightAction commitContinuationSelection(GamePlayer player, AbilityInstance ability, AbilityTarget target, UUID promptId) {
        captureSelection(player, ability, target);
        var selection = selections.get(ability.instanceId());
        if (!selection.eligible(session)) throw new IllegalStateException("Continuation not eligible for admission");
        var action = selection.lock(session);
        session.adminDecisionProvenance().execution(player.id(), promptId, action.executionId());
        admitted.put(selection.selectionId(), action);
        nightChoices.put(ability.instanceId(), new NightChoice.Selected(target));
        commit(action);
        return action;
    }

    private void recordSelectedNightDecision(GamePlayer player, AbilityInstance ability, AbilityTarget target,
            net.methanium.veiled.game.history.ActionExecutionId executionId) {
        session.adminDecisionProvenance().execution(player.id(), ability.instanceId(), executionId);
        session.ledger().abilityDecision(session.factContext(), new net.methanium.veiled.game.history.AbilityDecisionRecord(
            player.id(), ability.instanceId(), ability.definition().id(),
            net.methanium.veiled.game.history.AbilityDecisionRecord.DecisionKind.SELECTED, target, ability.definition().trigger(), executionId));
        recordDirectNightTargets(player, ability, target);
        net.methanium.veiled.game.core.CoreProposedSelectionRules.locked(session, player.id(), ability.instanceId(),
            ability.definition().id(), ability.definition().trigger(), target);
    }

    public Map<UUID, AbilityIntent> lockAllAndSnapshot() {
        if (!session.choices().pending().isEmpty()) throw new IllegalStateException("Deferred choices must settle before admission");
        if (inputsFrozen && lockedSnapshot == null) lockedSnapshot = admittedPackage;
        if (lockedSnapshot != null) {
            decisionCommit.commit(session);
            return lockedSnapshot.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                value -> value.ability().instanceId(), LockedNightAction::intent));
        }
        if (!allNightDecisionsResolved()) {
            throw new IllegalStateException("Cannot lock night with unresolved decisions");
        }
        lockedSnapshot = admit(freeze());
        decisionCommit.commit(session);
        return lockedSnapshot.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
            value -> value.ability().instanceId(), LockedNightAction::intent));
    }

    private NightPreparation.DecisionCommit decisionCommit = new NightPreparation.DecisionCommit(List.of());

    NightPreparation.DecisionCommit decisionCommit() { return decisionCommit; }

    private void freezePassedDecisions() {
        var passes = new java.util.ArrayList<NightPreparation.PassedDecision>();
        for (var player : session.players()) for (var ability : player.abilities()) {
            if (!(nightChoices.get(ability.instanceId()) instanceof NightChoice.Passed)) continue;
            passes.add(new NightPreparation.PassedDecision(
                new net.methanium.veiled.game.history.AbilityDecisionRecord(player.id(), ability.instanceId(), ability.definition().id(),
                    net.methanium.veiled.game.history.AbilityDecisionRecord.DecisionKind.PASSED, null,
                    ability.definition().trigger(), net.methanium.veiled.game.history.ActionExecutionId.create()), session.round()));
        }
        decisionCommit = new NightPreparation.DecisionCommit(passes);
    }

    private void captureSelection(GamePlayer player, AbilityInstance ability, AbilityTarget target) {
        UUID id = UUID.nameUUIDFromBytes((session.matchId() + ":selection:" + selectionSequence++)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        selections.put(ability.instanceId(), new NightSelection(id,
            new AbilityIntent(player.id(), ability.instanceId(), target), ability, session.round(),
            player.roleGeneration(), player.lifeRevision(), ability.definition().effectiveTargetSpec(
                new TargetSpecContext(session, player, ability))));
    }

    public List<NightSelection> freeze() {
        if (!inputsFrozen) freezePassedDecisions();
        inputsFrozen = true;
        finalizedPlayers.addAll(session.players().stream().map(GamePlayer::id).toList());
        return selections.values().stream().filter(value -> nightChoices.get(value.ability().instanceId()) instanceof NightChoice.Selected)
            .sorted(java.util.Comparator.comparingInt((NightSelection value) -> session.player(value.intent().actorId()).seatIndex())
                .thenComparing(value -> value.ability().definition().id())).toList();
    }

    public List<LockedNightAction> admit(List<NightSelection> frozen) {
        admittedPackage = frozen.stream().filter(value -> value.eligible(session)).map(value -> {
            var action = value.lock(session);
            admitted.put(value.selectionId(), action);
            return action;
        }).toList();
        decisionCommit.admit(admittedPackage);
        return admittedPackage;
    }

    public void commit(LockedNightAction action) {
        if (!admitted(action)) throw new IllegalStateException("Action not admitted");
        if (!committedSelections.add(action.selection().selectionId())) return;
        var ability = action.ability();
        var player = session.player(action.actor());
        var target = action.intent().target();
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
                || ability.definition().consumptionTiming() == ConsumptionTiming.ON_LOCK) ability.consume();
        recordSelectedNightDecision(player, ability, target, action.executionId());
        net.methanium.veiled.game.core.CoreProposedCommitments.locked(session, action);
        if (session.journal() != null) session.journal().abilityChoice(player.id(), ability.definition().id(), target);
        recordPublicAction(player, ability, target);
        session.apparentRoles().committed(player, ability, NightDecisionState.SELECTED, target);
        decisionChanged(player, ability, DecisionOrigin.PLAYER, true);
        if (ability.definition().resolutionTiming() == ResolutionTiming.IMMEDIATE) {
            var result = executor.executeLocked(action);
            completedImmediateNightSelections.put(ability.instanceId(), target);
            session.resolution().enqueueResolutions(List.of(result), net.methanium.veiled.game.DeathCause.ABILITY);
        }
    }

    public void beginNight() {
        selectionWindowId = UUID.randomUUID();
        session.adminDecisionProvenance().beginNight();
        admittedPackage = List.of();
        lockedSnapshot = null;
        committedSelections.clear();
        decisionCommit = new NightPreparation.DecisionCommit(List.of());
        inputsFrozen = false;
        selections.clear();
        admitted.clear();
        session.choices().openBoundary();
        session.selectedRoles().expireGrants();
        session.nightResponses().clear();
        session.lunaticObservations().beginNight();
        session.apparentRoles().beginNight();
        accepted.clear();
        nightChoices.clear();
        completedImmediateNightSelections.clear();
        finalizedPlayers.clear();
        selectionConsumption.clear();
        autoPassDeadlines.clear();
        autoPassCancelled.clear();
        tickAutoPass();
        session.audit("night_start", Long.toString(session.currentTick()));
    }

    public NightDecisionState peekNightDecisionState(GamePlayer player, AbilityInstance ability) {
        var selection = selections.get(ability.instanceId());
        boolean stale = !inputsFrozen && selection != null && (selection.lifeRevision() != player.lifeRevision()
            || selection.roleGeneration() != player.roleGeneration());
        NightChoice choice = stale ? null : nightChoices.get(ability.instanceId());
        if (choice instanceof NightChoice.Selected || completedImmediateNightSelections.containsKey(ability.instanceId()))
            return NightDecisionState.SELECTED;
        if (choice instanceof NightChoice.Passed) return NightDecisionState.PASSED;
        if (!nightDecisionApplies(player, ability) && !selectionConsumption.contains(ability.instanceId()))
            return NightDecisionState.NOT_APPLICABLE;
        return NightDecisionState.UNRESOLVED;
    }

    public net.methanium.veiled.game.admin.AdminResult selectNightIfMissing(UUID playerId, UUID instanceId,
            AbilityTarget target, Runnable beforeCommit) {
        var player = session.player(playerId);
        var ability = editableAdminNight(player, instanceId);
        if (peekNightDecisionState(player, ability) != NightDecisionState.UNRESOLVED)
            return net.methanium.veiled.game.admin.AdminResult.unchanged("already_answered");
        select(playerId, instanceId, target, DecisionOrigin.FORCED, beforeCommit);
        return net.methanium.veiled.game.admin.AdminResult.applied("night_selected");
    }

    private AbilityInstance editableAdminNight(GamePlayer player, UUID id) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION || inputsFrozen || nightSelectionLocked(player.id()))
            throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        var ability = session.findAbility(player, id);
        if (ability.definition().actionWindow() != ActionWindow.NIGHT) throw new GameRuleException("ABILITY_HAS_NO_NIGHT_DECISION");
        return ability;
    }

    public net.methanium.veiled.game.admin.AdminResult passNightIfMissing(UUID playerId, UUID id,
            boolean allowRequired, Runnable beforeCommit) {
        var player = session.player(playerId);
        var ability = editableAdminNight(player, id);
        if (peekNightDecisionState(player, ability) != NightDecisionState.UNRESOLVED)
            return net.methanium.veiled.game.admin.AdminResult.unchanged("already_answered");
        if (!allowRequired && ability.definition().choiceRequirement() == ChoiceRequirement.REQUIRED)
            return net.methanium.veiled.game.admin.AdminResult.rejected(
                net.methanium.veiled.game.admin.AdminResult.Code.UNAVAILABLE, "recovery_not_configured");
        beforeCommit.run();
        refundSelection(ability);
        selections.remove(id);
        nightChoices.put(id, new NightChoice.Passed());
        autoPassDeadlines.remove(id);
        autoPassCancelled.add(id);
        decisionChanged(player, ability, DecisionOrigin.FORCED, false);
        session.audit("night_force_skip", playerId + ":" + ability.definition().id());
        return net.methanium.veiled.game.admin.AdminResult.applied("night_passed");
    }

    public int autoPassSecondsRemaining(UUID abilityInstanceId) {
        Long deadline = autoPassDeadlines.get(abilityInstanceId);
        return deadline == null ? 0 : (int) Math.max(0, (deadline - session.currentTick() + 19) / 20);
    }

    public void tickAutoPass() {
        for (GamePlayer player : session.players()) {
            boolean changed = false;
            for (AbilityInstance ability : player.abilities()) {
                UUID id = ability.instanceId();
                if (ability.definition().choiceRequirement() != ChoiceRequirement.OPTIONAL
                        || "po_kill".equals(ability.definition().id()) || autoPassCancelled.contains(id)
                        || nightDecisionState(player, ability) != NightDecisionState.UNRESOLVED) {
                    changed |= autoPassDeadlines.remove(id) != null;
                    continue;
                }
                Long deadline = autoPassDeadlines.get(id);
                if (deadline == null) {
                    autoPassDeadlines.put(id, session.currentTick() + 400);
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
        if (nightChoices.get(abilityInstanceId) instanceof NightChoice.Selected selected) return selected.target();
        return completedImmediateNightSelections.get(abilityInstanceId);
    }

    private boolean ownsAbility(GamePlayer player, UUID abilityInstanceId) {
        return player.abilities().stream().anyMatch(ability -> ability.instanceId().equals(abilityInstanceId));
    }

    public boolean nightSelectionLocked(UUID player) {
        return finalizedPlayers.contains(player);
    }

    /** Concealed rebasing does not repeat commitments, consumption, or selection triggers. */
    public void installApparentDecision(GamePlayer player, AbilityInstance ability, NightDecisionState state, AbilityTarget target) {
        if (ability.nature() != AbilityNature.APPARENT) throw new IllegalArgumentException("Not apparent");
        switch (state) {
            case SELECTED -> nightChoices.put(ability.instanceId(), new NightChoice.Selected(java.util.Objects.requireNonNull(target)));
            case PASSED -> nightChoices.put(ability.instanceId(), new NightChoice.Passed());
            default -> nightChoices.remove(ability.instanceId());
        }
        accepted.put(ability.instanceId(), new Accepted(state, target, DecisionOrigin.CONVERSION));
        if (state == NightDecisionState.SELECTED) captureSelection(player, ability, target);
    }

    public NightDecisionState nightDecisionState(GamePlayer player, AbilityInstance ability) {
        var selection = selections.get(ability.instanceId());
        if (!inputsFrozen && selection != null && (selection.lifeRevision() != player.lifeRevision()
                || selection.roleGeneration() != player.roleGeneration())) {
            nightChoices.remove(ability.instanceId());
            selections.remove(ability.instanceId());
        }
        NightChoice choice = nightChoices.get(ability.instanceId());
        if (choice instanceof NightChoice.Selected) return NightDecisionState.SELECTED;
        if (completedImmediateNightSelections.containsKey(ability.instanceId())) return NightDecisionState.SELECTED;
        if (choice instanceof NightChoice.Passed) return NightDecisionState.PASSED;
        if (!nightDecisionApplies(player, ability) && !selectionConsumption.contains(ability.instanceId()))
            return NightDecisionState.NOT_APPLICABLE;
        return NightDecisionState.UNRESOLVED;
    }

    public boolean nightComplete(GamePlayer player) {
        return player.abilities().stream()
            .map(ability -> nightDecisionState(player, ability))
            .noneMatch(state -> state == NightDecisionState.UNRESOLVED)
            && session.collectiveNightActions().nightComplete(player.id());
    }

    public boolean allNightDecisionsResolved() {
        return session.players().stream().allMatch(this::nightComplete);
    }

    public boolean nightReady(UUID playerId) {
        return nightComplete(session.player(playerId));
    }

    public boolean allNightPlayersReady() { return session.players().stream().allMatch(player -> nightReady(player.id())); }

    private List<AbilityInstance> unresolvedNightAbilities(GamePlayer player) {
        return player.abilities().stream()
            .filter(ability -> nightDecisionState(player, ability) == NightDecisionState.UNRESOLVED)
            .toList();
    }

    public List<AbilityInstance> unresolvedRequiredNightAbilities(GamePlayer player) {
        return unresolvedNightAbilities(player).stream()
            .filter(ability -> ability.definition().choiceRequirement() == ChoiceRequirement.REQUIRED)
            .toList();
    }

    public List<AbilityInstance> unresolvedOptionalNightAbilities(GamePlayer player) {
        return unresolvedNightAbilities(player).stream()
            .filter(ability -> ability.definition().choiceRequirement() == ChoiceRequirement.OPTIONAL)
            .toList();
    }

    public List<NightBlocker> nightBlockers() {
        return session.players().stream().filter(player -> !nightReady(player.id())).map(player -> new NightBlocker(
            player.id(), player.connected(),
            java.util.stream.Stream.concat(
                unresolvedRequiredNightAbilities(player).stream().map(ability -> ability.definition().id()),
                session.collectiveNightActions().unresolvedRequiredIds(player.id()).stream().map(UUID::toString))
                .sorted().toList(),
            unresolvedOptionalNightAbilities(player).stream().map(ability -> ability.definition().id()).sorted().toList()
        )).toList();
    }

    public void passNightAbility(UUID playerId, UUID abilityInstanceId) {
        AbilityInstance ability = editableNightAbility(playerId, abilityInstanceId);
        if (ability.definition().choiceRequirement() == ChoiceRequirement.REQUIRED) {
            throw new GameRuleException("ABILITY_REQUIRES_CHOICE");
        }
        session.adminDecisionProvenance().playerEdited(playerId, abilityInstanceId);
        refundSelection(ability);
        nightChoices.put(abilityInstanceId, new NightChoice.Passed());
        decisionChanged(session.player(playerId), ability, DecisionOrigin.PLAYER, false);
        autoPassDeadlines.remove(abilityInstanceId);
        autoPassCancelled.add(abilityInstanceId);
        session.audit("night_pass", playerId + ":" + ability.definition().id());
    }

    public void clearNightDecision(UUID playerId, UUID abilityInstanceId) {
        AbilityInstance ability = editableNightAbility(playerId, abilityInstanceId);
        session.adminDecisionProvenance().playerEdited(playerId, abilityInstanceId);
        refundSelection(ability);
        nightChoices.remove(abilityInstanceId);
        decisionChanged(session.player(playerId), ability, DecisionOrigin.PLAYER, false);
        autoPassDeadlines.remove(abilityInstanceId);
        autoPassCancelled.add(abilityInstanceId);
        session.audit("night_decision_clear", playerId + ":" + abilityInstanceId);
    }

    private AbilityInstance editableNightAbility(UUID playerId, UUID abilityInstanceId) {
        if (inputsFrozen) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        if (session.phase() != MatchPhase.NIGHT_SELECTION) {
            throw new GameRuleException("NOT_NIGHT");
        }
        if (nightSelectionLocked(playerId)) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        GamePlayer player;
        AbilityInstance ability;
        try {
            player = session.player(playerId);
            ability = session.findAbility(player, abilityInstanceId);
        } catch (IllegalArgumentException exception) {
            throw new GameRuleException("ABILITY_NOT_OWNED");
        }
        if (completedImmediateNightSelections.containsKey(abilityInstanceId)) {
            throw new GameRuleException("NIGHT_ACTION_ALREADY_USED");
        }
        if (!nightDecisionApplies(player, ability) && !nightChoices.containsKey(abilityInstanceId)) {
            throw new GameRuleException("ABILITY_HAS_NO_NIGHT_DECISION");
        }
        return ability;
    }

    public int forceResolveNightDecisions() {
        int forced = 0;
        for (GamePlayer player : session.players()) {
            for (AbilityInstance ability : player.abilities()) {
                if (nightDecisionState(player, ability) != NightDecisionState.UNRESOLVED) continue;
                nightChoices.put(ability.instanceId(), new NightChoice.Passed());
                decisionChanged(player, ability, DecisionOrigin.FORCED, false);
                session.audit("night_force_skip", player.id() + ":" + ability.definition().id());
                forced++;
            }
        }
        return forced;
    }

    public int forceResolveNightDecisions(UUID playerId) {
        GamePlayer player = session.player(playerId);
        int forced = 0;
        for (AbilityInstance ability : player.abilities()) {
            if (nightDecisionState(player, ability) != NightDecisionState.UNRESOLVED) continue;
            nightChoices.put(ability.instanceId(), new NightChoice.Passed());
            decisionChanged(player, ability, DecisionOrigin.FORCED, false);
            session.audit("night_force_skip", player.id() + ":" + ability.definition().id());
            forced++;
        }
        return forced;
    }

    private void refundSelection(AbilityInstance ability) {
        if (selectionConsumption.remove(ability.instanceId())) ability.refundOneUse();
    }

    public void invalidateAbility(UUID abilityInstanceId) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) return;
        for (GamePlayer player : session.players()) {
            if (nightSelectionLocked(player.id())) continue;
            for (AbilityInstance ability : player.abilities()) {
                if (ability.instanceId().equals(abilityInstanceId)) {
                    session.adminDecisionProvenance().playerEdited(player.id(), abilityInstanceId);
                    refundSelection(ability);
                    nightChoices.remove(abilityInstanceId);
                    decisionChanged(player, ability, DecisionOrigin.FORCED, false);
                    return;
                }
            }
        }
    }

    private boolean nightDecisionApplies(GamePlayer player, AbilityInstance ability) {
        if (ability.nature() != AbilityNature.APPARENT
                && !net.methanium.veiled.game.role.synergy.RoleCapabilities.teamAllows(player, ability)) return false;
        if (!session.selectedRoles().grantAvailable(ability)) return false;
        if (net.methanium.veiled.game.core.CoreProposedCommitments.replacedNightAttack(session, player, ability)) return false;
        if (session.phase() != MatchPhase.NIGHT_SELECTION) return false;
        AbilityDefinition definition = ability.definition();
        if (definition.actionWindow() != net.methanium.veiled.game.ability.ActionWindow.NIGHT) return false;
        if (!ability.hasUses()) return false;
        if (!lifePolicyAllows(player, definition.ownerLifePolicy())) return false;
        if (session.statuses().hasFlag(player, StatusFlag.BLOCK_ACTIVE_ABILITIES)) return false;
        if (definition.choiceRequirement() == ChoiceRequirement.REQUIRED && !AbilityTargetValidator.hasLegalTarget(
                session, player, ability, definition.effectiveTargetSpec(new TargetSpecContext(session, player, ability)))) return false;
        return definition.availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null));
    }

    private boolean lifePolicyAllows(GamePlayer player, OwnerLifePolicy policy) {
        return switch (policy) {
            case ALIVE_ONLY -> player.alive();
            case DEAD_ONLY -> !player.alive();
            case ALIVE_OR_DEAD -> true;
            case ON_DEATH_ONLY -> false;
        };
    }

    private void validateUse(GamePlayer player, AbilityInstance ability, AbilityTarget target, boolean editing) {
        if (ability.definition().actionWindow() == ActionWindow.NIGHT && inputsFrozen) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        if (ability.nature() != AbilityNature.APPARENT
                && !net.methanium.veiled.game.role.synergy.RoleCapabilities.teamAllows(player, ability)) throw new GameRuleException("ABILITY_UNAVAILABLE");
        if (!session.selectedRoles().grantAvailable(ability)) throw new GameRuleException("ABILITY_UNAVAILABLE");
        if (net.methanium.veiled.game.core.CoreProposedCommitments.replacedNightAttack(session, player, ability))
            throw new GameRuleException("ABILITY_NOT_AVAILABLE");
        AbilityDefinition definition = ability.definition();
        if (!editing && !ability.hasUses()) throw new GameRuleException("NO_USES_REMAINING");
        if (!lifePolicyAllows(player, definition.ownerLifePolicy())) {
            throw new GameRuleException("ABILITY_LIFE_STATE_DISALLOWED");
        }
        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null))) {
            throw new GameRuleException("ABILITY_UNAVAILABLE");
        }
        if (session.statuses().hasFlag(player, StatusFlag.BLOCK_ACTIVE_ABILITIES)) {
            throw new GameRuleException("ACTIVE_ABILITIES_BLOCKED");
        }
        ActionWindow window = definition.actionWindow();
        if (window == ActionWindow.NONE) {
            throw new GameRuleException("ABILITY_NOT_MANUAL");
        }
        if (!ActionWindowRules.allows(session, window)) {
            throw new GameRuleException(switch (window) {
                case FREE_DAY -> "NOT_FREE_DAY";
                case OPEN_DAY -> "NOT_OPEN_DAY";
                case NIGHT -> "NOT_NIGHT";
                case ANY_TIME -> "ABILITY_WINDOW_CLOSED";
                case NONE -> throw new IllegalStateException("NONE handled above");
            });
        }
        TargetSpec targetSpec = definition.effectiveTargetSpec(new TargetSpecContext(session, player, ability));
        if (!AbilityTargetValidator.valid(session, player, ability, targetSpec, target)) {
            throw new GameRuleException("INVALID_TARGET");
        }
        if (window == ActionWindow.NIGHT && nightSelectionLocked(player.id())) {
            throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        }
        if (window == ActionWindow.NIGHT
                && definition.resolutionTiming() == ResolutionTiming.IMMEDIATE
                && completedImmediateNightSelections.containsKey(ability.instanceId())) {
            throw new GameRuleException("NIGHT_ACTION_ALREADY_USED");
        }
    }

    private void recordPublicAction(GamePlayer actor, AbilityInstance ability, AbilityTarget target) {
        if (ability.definition().actionVisibility() == net.methanium.veiled.game.ability.ActionVisibility.PUBLIC) {
            session.ledger().publicAction(session.factContext(), new PublicActionRecord(session.round(), session.currentTick(), actor.id(),
                ability.definition().id(), target));
        }
    }

}
