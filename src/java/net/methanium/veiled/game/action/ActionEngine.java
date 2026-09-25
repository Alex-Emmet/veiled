package net.methanium.veiled.game.action;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.ResolutionTiming;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.ability.AbilityTargetValidator;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.status.StatusFlag;
import net.methanium.veiled.game.history.PublicActionRecord;
import net.methanium.veiled.server.GameRuleException;

public final class ActionEngine {
    private final GameSession session;
    private final AbilityExecutor executor;
    private final EffectResolver effects;
    private final Map<UUID, AbilityIntent> nightIntents = new HashMap<>();
    private final Map<UUID, AbilityTarget> completedImmediateNightSelections = new HashMap<>();
    private final Set<UUID> lockedPlayers = new HashSet<>();
    private final Set<UUID> selectionConsumption = new HashSet<>();
    private final Set<UUID> passedNightAbilities = new HashSet<>();
    private final Set<UUID> readyPlayers = new HashSet<>();

    public ActionEngine(GameSession session, AbilityExecutor executor, EffectResolver effects) {
        this.session = session;
        this.executor = executor;
        this.effects = effects;
    }

    public void select(UUID playerId, UUID abilityInstanceId, AbilityTarget target) {
        GamePlayer player;
        AbilityInstance ability;
        try {
            player = session.player(playerId);
            ability = session.findAbility(player, abilityInstanceId);
        } catch (IllegalArgumentException exception) {
            throw new GameRuleException("Ability does not belong to player");
        }
        validateUse(player, ability, target);
        passedNightAbilities.remove(ability.instanceId());

        if (ability.definition().resolutionTiming() == ResolutionTiming.IMMEDIATE) {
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
                session.audit("immediate_night_selection", playerId + ":" + ability.definition().id() + ":" + target);
            }
            session.views().publishAll();
            return;
        }

        nightIntents.put(abilityInstanceId, new AbilityIntent(playerId, abilityInstanceId, target));
        session.audit("ability_selection", playerId + ":" + abilityInstanceId + ":" + target);
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
                && selectionConsumption.add(abilityInstanceId)) {
            ability.consume();
        }
    }

    private void lockPlayer(GamePlayer player) {
        if (!lockedPlayers.add(player.id())) return;
        for (AbilityIntent intent : nightIntents.values()) {
            if (!intent.actorId().equals(player.id())) continue;
            AbilityInstance ability = session.findAbility(player, intent.abilityInstanceId());
            if (session.journal() != null) {
                session.journal().abilityChoice(player.id(), ability.definition().id(), intent.target());
            }
            if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_LOCK) {
                ability.consume();
            }
            recordPublicAction(player, ability, intent.target());
        }
        session.audit("night_lock", player.id().toString());
    }

    public Map<UUID, AbilityIntent> lockAllAndSnapshot() {
        if (!allNightDecisionsResolved()) {
            throw new IllegalStateException("Cannot lock night with unresolved decisions");
        }
        for (GamePlayer player : session.players()) lockPlayer(player);
        return Map.copyOf(nightIntents);
    }

    public void beginNight() {
        nightIntents.clear();
        completedImmediateNightSelections.clear();
        lockedPlayers.clear();
        selectionConsumption.clear();
        passedNightAbilities.clear();
        readyPlayers.clear();
        session.audit("night_start", Long.toString(session.currentTick()));
    }

    public AbilityTarget selectedTarget(UUID actor, UUID abilityInstanceId) {
        AbilityIntent intent = nightIntents.get(abilityInstanceId);
        if (intent != null && intent.actorId().equals(actor)) return intent.target();
        GamePlayer player = session.findPlayer(actor);
        if (player == null || !ownsAbility(player, abilityInstanceId)) return null;
        return completedImmediateNightSelections.get(abilityInstanceId);
    }

    private boolean ownsAbility(GamePlayer player, UUID abilityInstanceId) {
        return player.abilities().stream().anyMatch(ability -> ability.instanceId().equals(abilityInstanceId));
    }

    public boolean selectionLocked(UUID player) {
        return lockedPlayers.contains(player);
    }

    public NightDecisionState nightDecisionState(GamePlayer player, AbilityInstance ability) {
        AbilityIntent selected = nightIntents.get(ability.instanceId());
        if (selected != null && selected.actorId().equals(player.id())) return NightDecisionState.SELECTED;
        if (completedImmediateNightSelections.containsKey(ability.instanceId())) return NightDecisionState.SELECTED;
        if (passedNightAbilities.contains(ability.instanceId())) return NightDecisionState.PASSED;
        if (!nightDecisionApplies(player, ability)) return NightDecisionState.NOT_APPLICABLE;
        return NightDecisionState.UNRESOLVED;
    }

    public boolean nightComplete(GamePlayer player) {
        return player.abilities().stream()
            .map(ability -> nightDecisionState(player, ability))
            .noneMatch(state -> state == NightDecisionState.UNRESOLVED);
    }

    public boolean nightReady(GamePlayer player) {
        return readyPlayers.contains(player.id());
    }

    public boolean canReadyNight(GamePlayer player) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION || selectionLocked(player.id())) return false;
        return player.abilities().stream()
            .filter(ability -> nightDecisionState(player, ability) == NightDecisionState.UNRESOLVED)
            .noneMatch(ability -> ability.definition().choiceRequirement() == ChoiceRequirement.REQUIRED);
    }

    public void readyNight(UUID playerId) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) throw new GameRuleException("Not during night selection");
        GamePlayer player = session.player(playerId);
        if (nightReady(player)) throw new GameRuleException("Player is already ready");
        if (!canReadyNight(player)) throw new GameRuleException("Required night choices are unresolved");
        for (AbilityInstance ability : player.abilities()) {
            if (nightDecisionState(player, ability) != NightDecisionState.UNRESOLVED) continue;
            passedNightAbilities.add(ability.instanceId());
            session.audit("night_ready_pass", player.id() + ":" + ability.definition().id());
        }
        lockPlayer(player);
        readyPlayers.add(player.id());
        session.audit("night_ready", player.id().toString());
    }

    public boolean allConnectedPlayersReady() {
        return session.players().stream().filter(GamePlayer::connected).allMatch(this::nightReady);
    }

    public boolean allNightDecisionsResolved() {
        return session.players().stream().allMatch(this::nightComplete);
    }

    public void passNightAbility(UUID playerId, UUID abilityInstanceId) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) {
            throw new GameRuleException("Not during night selection");
        }
        GamePlayer player = session.player(playerId);
        if (selectionLocked(playerId)) throw new GameRuleException("Night choices are already locked");
        AbilityInstance ability = session.findAbility(player, abilityInstanceId);
        if (!nightDecisionApplies(player, ability)) {
            throw new GameRuleException("Ability does not require a night decision");
        }
        if (ability.definition().choiceRequirement() == ChoiceRequirement.REQUIRED) {
            throw new GameRuleException("Ability requires a choice");
        }
        nightIntents.remove(abilityInstanceId);
        passedNightAbilities.add(abilityInstanceId);
        session.audit("night_pass", playerId + ":" + ability.definition().id());
    }

    public void clearNightDecision(UUID playerId, UUID abilityInstanceId) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) {
            throw new GameRuleException("Not during night selection");
        }
        GamePlayer player = session.player(playerId);
        if (selectionLocked(playerId)) throw new GameRuleException("Night choices are already locked");
        session.findAbility(player, abilityInstanceId);
        if (completedImmediateNightSelections.containsKey(abilityInstanceId)) {
            throw new GameRuleException("Immediate night action has already resolved");
        }
        AbilityIntent intent = nightIntents.get(abilityInstanceId);
        if (intent != null && !intent.actorId().equals(playerId)) {
            throw new GameRuleException("Ability does not belong to player");
        }
        nightIntents.remove(abilityInstanceId);
        passedNightAbilities.remove(abilityInstanceId);
        session.audit("night_decision_clear", playerId + ":" + abilityInstanceId);
    }

    public int forceResolveNightDecisions(java.util.function.Predicate<GamePlayer> playerFilter) {
        int forced = 0;
        for (GamePlayer player : session.players()) {
            if (!playerFilter.test(player)) continue;
            for (AbilityInstance ability : player.abilities()) {
                if (nightDecisionState(player, ability) != NightDecisionState.UNRESOLVED) continue;
                passedNightAbilities.add(ability.instanceId());
                session.audit("night_force_skip", player.id() + ":" + ability.definition().id());
                forced++;
            }
        }
        return forced;
    }

    public int forceResolveNightDecisions() {
        return forceResolveNightDecisions(ignored -> true);
    }

    private boolean nightDecisionApplies(GamePlayer player, AbilityInstance ability) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) return false;
        AbilityDefinition definition = ability.definition();
        if (definition.actionWindow() != net.methanium.veiled.game.ability.ActionWindow.NIGHT) return false;
        if (!ability.hasUses()) return false;
        if (!lifePolicyAllows(player, definition.ownerLifePolicy())) return false;
        if (session.statuses().hasFlag(player, StatusFlag.BLOCK_ACTIVE_ABILITIES)) return false;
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

    private void validateUse(GamePlayer player, AbilityInstance ability, AbilityTarget target) {
        AbilityDefinition definition = ability.definition();
        if (!ability.hasUses()) throw new GameRuleException("No uses remaining");
        if (!lifePolicyAllows(player, definition.ownerLifePolicy())) {
            throw new GameRuleException("Owner life state disallows ability");
        }
        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null))) {
            throw new GameRuleException("Ability is not currently available");
        }
        if (session.statuses().hasFlag(player, StatusFlag.BLOCK_ACTIVE_ABILITIES)) {
            throw new GameRuleException("Active abilities are blocked");
        }
        TargetSpec targetSpec = definition.effectiveTargetSpec(new TargetSpecContext(session, player, ability));
        if (!AbilityTargetValidator.valid(session, player, ability, targetSpec, target)) {
            throw new GameRuleException("Invalid target");
        }
        switch (definition.actionWindow()) {
            case FREE_DAY -> {
                if (session.phase() != MatchPhase.FREE_DAY) throw new GameRuleException("Not during free day");
            }
            case NIGHT -> {
                if (session.phase() != MatchPhase.NIGHT_SELECTION) throw new GameRuleException("Not during night");
                if (selectionLocked(player.id())) throw new GameRuleException("Night choices are already locked");
            }
            case NONE -> throw new GameRuleException("Triggered ability cannot be manually used");
        }
    }

    private void recordPublicAction(GamePlayer actor, AbilityInstance ability, AbilityTarget target) {
        if (ability.definition().actionVisibility() == net.methanium.veiled.game.ability.ActionVisibility.PUBLIC) {
            session.ledger().publicAction(new PublicActionRecord(session.round(), session.currentTick(), actor.id(),
                ability.definition().id(), target));
        }
    }
}
