package net.methanium.veiled.game.mechanics.action;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.night.NightDecisionCoordinator;
import net.methanium.veiled.game.mechanics.action.night.NightPreparation;

import net.methanium.veiled.game.mechanics.action.intent.ActionOutcome;
import net.methanium.veiled.game.mechanics.action.eligibility.ActionCommitmentScope;
import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.intent.NightSelection;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class ActionEngine {
    public record NightBlocker(UUID playerId, boolean connected, List<String> unresolvedRequired,
            List<String> unresolvedOptional) {}

    private final NightDecisionCoordinator decisions;
    private final ActionCommitmentScope commitments;
    private final GameSession session;

    public ActionEngine(GameSession session, AbilityExecutor executor, EffectResolver effects) {
        this.session = session;
        decisions = new NightDecisionCoordinator(session, executor);
        commitments = java.util.Objects.requireNonNull(session.content().ruleContributions().actionCommitments().apply(session));
    }

    public ActionCommitmentScope commitments() { return commitments; }

    public UUID selectionWindowId() {
        return decisions.selectionWindowId();
    }

    public boolean inputsFrozen() {
        return decisions.inputsFrozen();
    }

    public boolean admitted(LockedNightAction action) {
        return decisions.admitted(action);
    }

    public boolean admitted(AbilityIntent intent) {
        return decisions.admitted(intent);
    }

    public LockedNightAction captured(AbilityIntent intent) {
        return decisions.captured(intent);
    }

    public ActionOutcome select(UUID playerId, UUID abilityInstanceId, AbilityTarget target) {
        return decisions.select(playerId, abilityInstanceId, target);
    }

    public LockedNightAction commitContinuationSelection(GamePlayer player, AbilityInstance ability, AbilityTarget target, UUID promptId) {
        return decisions.commitContinuationSelection(player, ability, target, promptId);
    }

    NightDecisionCoordinator decisionCoordinator() { return decisions; }

    public NightPreparation prepareNight(net.methanium.veiled.game.mechanics.action.resolution.NightResolver resolver) {
        return new NightPreparation(session, resolver, decisions);
    }

    public void beginNight() {
        decisions.beginNight();
    }

    public net.methanium.veiled.game.mechanics.action.query.ActionDecisionSnapshot decisionSnapshot(
            GamePlayer player, AbilityInstance ability) {
        return decisions.decisionSnapshot(player, ability);
    }

    public boolean manualSelectionAvailable(GamePlayer player, AbilityInstance ability) {
        return !session.paused() && decisions.manualSelectionAvailable(player, ability);
    }

    public NightDecisionState peekNightDecisionState(GamePlayer player, AbilityInstance ability) {
        return decisions.peekNightDecisionState(player, ability);
    }

    public net.methanium.veiled.game.participant.admin.AdminResult selectNightIfMissing(UUID playerId, UUID instanceId,
            AbilityTarget target, Runnable beforeCommit) {
        return decisions.selectNightIfMissing(playerId, instanceId, target, beforeCommit);
    }

    public net.methanium.veiled.game.participant.admin.AdminResult passNightIfMissing(UUID playerId, UUID id,
            boolean allowRequired, Runnable beforeCommit) {
        return decisions.passNightIfMissing(playerId, id, allowRequired, beforeCommit);
    }

    public int autoPassSecondsRemaining(UUID abilityInstanceId) {
        return decisions.autoPassSecondsRemaining(abilityInstanceId);
    }

    public void tickAutoPass() {
        decisions.tickAutoPass();
    }

    public AbilityTarget selectedTarget(UUID actor, UUID abilityInstanceId) {
        return decisions.selectedTarget(actor, abilityInstanceId);
    }

    public boolean nightSelectionLocked(UUID player) {
        return decisions.nightSelectionLocked(player);
    }

    public void installApparentDecision(GamePlayer player, AbilityInstance ability, NightDecisionState state, AbilityTarget target) {
        decisions.installApparentDecision(player, ability, state, target);
    }

    public NightDecisionState nightDecisionState(GamePlayer player, AbilityInstance ability) {
        return decisions.nightDecisionState(player, ability);
    }

    public boolean nightComplete(GamePlayer player) {
        return decisions.nightComplete(player);
    }

    public boolean allNightDecisionsResolved() {
        return decisions.allNightDecisionsResolved();
    }

    public boolean nightReady(UUID playerId) {
        return decisions.nightReady(playerId);
    }

    public boolean allNightPlayersReady() {
        return decisions.allNightPlayersReady();
    }

    public List<AbilityInstance> unresolvedRequiredNightAbilities(GamePlayer player) {
        return decisions.unresolvedRequiredNightAbilities(player);
    }

    public List<AbilityInstance> unresolvedOptionalNightAbilities(GamePlayer player) {
        return decisions.unresolvedOptionalNightAbilities(player);
    }

    public List<NightBlocker> nightBlockers() {
        return decisions.nightBlockers();
    }

    public void passNightAbility(UUID playerId, UUID abilityInstanceId) {
        decisions.passNightAbility(playerId, abilityInstanceId);
    }

    public void clearNightDecision(UUID playerId, UUID abilityInstanceId) {
        decisions.clearNightDecision(playerId, abilityInstanceId);
    }

    public int forceResolveNightDecisions() {
        return decisions.forceResolveNightDecisions();
    }

    public int forceResolveNightDecisions(UUID playerId) {
        return decisions.forceResolveNightDecisions(playerId);
    }

    public void reconcilePlayer(GamePlayer player) { decisions.reconcilePlayer(player); }

    public void invalidateAbility(UUID abilityInstanceId) {
        decisions.invalidateAbility(abilityInstanceId);
    }
}
