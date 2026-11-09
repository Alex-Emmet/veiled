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
        if (session.phase() == MatchPhase.NIGHT_SELECTION) {
            if (!session.nightDeferrals().permitsSelection(ability)) throw new GameRuleException("ICE_WITCH_DECLARATION_PENDING");
            session.nightDeferrals().selected(ability);
        }
        autoPassDeadlines.remove(abilityInstanceId);
        autoPassCancelled.add(abilityInstanceId);

        if (ability.definition().resolutionTiming() == ResolutionTiming.IMMEDIATE
                && ability.definition().actionWindow() == ActionWindow.NIGHT
                && !ability.definition().id().equals("ice_witch_defer")
                && (session.nightDeferrals().active() || session.nightDeferrals().receivingDeferredNight())) {
            nightChoices.put(abilityInstanceId, new NightChoice.Selected(target));
            if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
                    && selectionConsumption.add(abilityInstanceId)) ability.consume();
            decisionChanged(player, ability, DecisionOrigin.PLAYER, false);
            return ActionOutcome.ACTOR_ONLY;
        }
        if (ability.definition().resolutionTiming() == ResolutionTiming.IMMEDIATE) {
            if (ability.definition().actionWindow() == ActionWindow.NIGHT) {
                recordSelectedNightDecision(player, ability, target);
            }
            if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION) {
                ability.consume();
            }
            AbilityResolution result = executor.execute(
                new AbilityIntent(playerId, abilityInstanceId, target), null);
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
                decisionChanged(player, ability, DecisionOrigin.PLAYER, false);
                session.audit("immediate_night_selection", playerId + ":" + ability.definition().id() + ":" + target);
            }
            if (ability.nature() == AbilityNature.APPARENT
                    && ability.definition().id().equals("hostage_kill")) {
                session.apparentRoles().state(player.id()).hostageOrderRound = session.round();
                session.lunaticObservations().accepted(player, ability, NightDecisionState.SELECTED, target, false,
                    DecisionOrigin.PLAYER);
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
        decisionChanged(player, ability, DecisionOrigin.PLAYER, false);
        return ActionOutcome.ACTOR_ONLY;
    }

    private void finalizePlayer(GamePlayer player) {
        if (!finalizedPlayers.add(player.id())) return;
        for (AbilityInstance ability : player.abilities().stream().sorted(java.util.Comparator.comparing(value -> value.definition().id())).toList()) {
            if (ability.definition().actionWindow() != ActionWindow.NIGHT) continue;
            AbilityTarget target = selectedTarget(player.id(), ability.instanceId());
            if (target != null) {
                if (!completedImmediateNightSelections.containsKey(ability.instanceId())) {
                    recordSelectedNightDecision(player, ability, target);
                }
                if (session.journal() != null) session.journal().abilityChoice(player.id(), ability.definition().id(), target);
            } else if (nightChoices.get(ability.instanceId()) instanceof NightChoice.Passed) {
                session.ledger().abilityDecision(session.factContext(), new net.methanium.veiled.game.history.AbilityDecisionRecord(
                    player.id(), ability.instanceId(), ability.definition().id(),
                    net.methanium.veiled.game.history.AbilityDecisionRecord.DecisionKind.PASSED, null,
                    ability.definition().trigger()));
            }
            NightChoice choice = nightChoices.get(ability.instanceId());
            if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_LOCK) {
                if (choice instanceof NightChoice.Selected) ability.consume();
            }
            if (choice instanceof NightChoice.Selected selected) recordPublicAction(player, ability, selected.target());
            session.apparentRoles().committed(player, ability, nightDecisionState(player, ability), target);
            decisionChanged(player, ability, DecisionOrigin.PLAYER, true);
        }
        session.audit("night_lock", player.id().toString());
    }

    private void recordDirectNightTargets(GamePlayer actor, AbilityInstance ability, AbilityTarget target) {
        session.selectedRoles().locked(actor, ability, target);
        if (ability.definition().trigger() != AbilityTrigger.ACTIVE_NIGHT || target == null) return;
        List<UUID> targets = target.explicitPlayers();
        if (targets.isEmpty()) return;

        session.ledger().causalFact(session.factContext(), new NightTargetCommitmentRecord(
            session.round(), actor.id(), ability.definition().id(), actor.effectiveTeam(), targets));
    }

    long commitContinuationSelection(GamePlayer player, AbilityInstance ability, AbilityTarget target) {
        nightChoices.put(ability.instanceId(), new NightChoice.Selected(target));
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
                || ability.definition().consumptionTiming() == ConsumptionTiming.ON_LOCK) ability.consume();
        recordSelectedNightDecision(player, ability, target);
        if (session.journal() != null) session.journal().abilityChoice(player.id(), ability.definition().id(), target);
        recordPublicAction(player, ability, target);
        return session.ledger().latestFactId();
    }

    private void recordSelectedNightDecision(GamePlayer player, AbilityInstance ability, AbilityTarget target) {
        session.ledger().abilityDecision(session.factContext(), new net.methanium.veiled.game.history.AbilityDecisionRecord(
            player.id(), ability.instanceId(), ability.definition().id(),
            net.methanium.veiled.game.history.AbilityDecisionRecord.DecisionKind.SELECTED, target, ability.definition().trigger()));
        recordDirectNightTargets(player, ability, target);
        net.methanium.veiled.game.core.CoreProposedSelectionRules.locked(session, player.id(), ability.instanceId(),
            ability.definition().id(), ability.definition().trigger(), target);
    }

    public Map<UUID, AbilityIntent> lockAllAndSnapshot() {
        if (!allNightDecisionsResolved()) {
            throw new IllegalStateException("Cannot lock night with unresolved decisions");
        }
        for (GamePlayer player : session.playersBySeat()) finalizePlayer(player);
        Map<UUID, AbilityIntent> snapshot = new HashMap<>();
        for (GamePlayer player : session.players()) {
            for (AbilityInstance ability : player.abilities()) {
                if (nightChoices.get(ability.instanceId()) instanceof NightChoice.Selected selected) {
                    snapshot.put(ability.instanceId(), new AbilityIntent(player.id(), ability.instanceId(), selected.target()));
                }
            }
        }
        return Map.copyOf(snapshot);
    }

    public void beginNight() {
        session.selectedRoles().expireGrants();
        session.nightResponses().clear();
        session.lunaticObservations().beginNight();
        session.apparentRoles().beginNight();
        accepted.clear();
        session.nightDeferrals().beginNight();
        nightChoices.clear();
        completedImmediateNightSelections.clear();
        finalizedPlayers.clear();
        selectionConsumption.clear();
        autoPassDeadlines.clear();
        autoPassCancelled.clear();
        tickAutoPass();
        session.audit("night_start", Long.toString(session.currentTick()));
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
    }

    public NightDecisionState nightDecisionState(GamePlayer player, AbilityInstance ability) {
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
        return nightComplete(session.player(playerId)) && session.nightResponses().ready(playerId);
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
                java.util.stream.Stream.concat(unresolvedRequiredNightAbilities(player).stream().map(ability -> ability.definition().id()),
                    session.nightResponses().ready(player.id()) ? java.util.stream.Stream.empty() : java.util.stream.Stream.of("night_response")),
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
        refundSelection(ability);
        nightChoices.put(abilityInstanceId, new NightChoice.Passed());
        decisionChanged(session.player(playerId), ability, DecisionOrigin.PLAYER, false);
        autoPassDeadlines.remove(abilityInstanceId);
        autoPassCancelled.add(abilityInstanceId);
        session.audit("night_pass", playerId + ":" + ability.definition().id());
    }

    public void clearNightDecision(UUID playerId, UUID abilityInstanceId) {
        AbilityInstance ability = editableNightAbility(playerId, abilityInstanceId);
        refundSelection(ability);
        nightChoices.remove(abilityInstanceId);
        decisionChanged(session.player(playerId), ability, DecisionOrigin.PLAYER, false);
        autoPassDeadlines.remove(abilityInstanceId);
        autoPassCancelled.add(abilityInstanceId);
        session.audit("night_decision_clear", playerId + ":" + abilityInstanceId);
    }

    private AbilityInstance editableNightAbility(UUID playerId, UUID abilityInstanceId) {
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
        if (ability.definition().id().equals("ice_witch_defer") && !session.nightDeferrals().permitsSelection(ability))
            throw new GameRuleException("NIGHT_CHOICES_LOCKED");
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
