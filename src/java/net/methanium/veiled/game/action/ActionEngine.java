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
    private final Set<UUID> lockedPlayers = new HashSet<>();
    private final Set<UUID> selectionConsumption = new HashSet<>();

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
        if (session.phase() == MatchPhase.NIGHT_SELECTION && player.nightReady()) {
            throw new GameRuleException("Night choices are already locked");
        }
        validateUse(player, ability, target);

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

    public void markReady(UUID playerId) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) return;
        GamePlayer player = session.player(playerId);
        var missing = missingRequiredNightChoices(player);
        if (!missing.isEmpty()) {
            throw new GameRuleException("Missing required night action: " + missing.stream()
                .map(value -> value.definition().id()).sorted().collect(java.util.stream.Collectors.joining(", ")));
        }
        lockPlayer(player);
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
        player.setNightReady(true);
        session.audit("night_lock", player.id().toString());
    }

    public Map<UUID, AbilityIntent> lockAllAndSnapshot() {
        for (GamePlayer player : session.players()) lockPlayer(player);
        return Map.copyOf(nightIntents);
    }

    public Map<UUID, AbilityIntent> lockedNightSnapshot() {
        return lockAllAndSnapshot();
    }

    public void beginNight() {
        nightIntents.clear();
        lockedPlayers.clear();
        selectionConsumption.clear();
        session.audit("night_start", Long.toString(session.currentTick()));
        for (GamePlayer player : session.players()) player.setNightReady(false);
    }

    public AbilityTarget selectedTarget(UUID actor, UUID abilityInstanceId) {
        AbilityIntent intent = nightIntents.get(abilityInstanceId);
        return intent != null && intent.actorId().equals(actor) ? intent.target() : null;
    }

    public boolean selectionLocked(UUID player) {
        return lockedPlayers.contains(player);
    }

    public boolean lockAllCompletePlayers() {
        boolean complete = true;
        for (GamePlayer player : session.players()) {
            if (!missingRequiredNightChoices(player).isEmpty()) {
                complete = false;
                continue;
            }
            lockPlayer(player);
        }
        return complete;
    }

    public void lockAllPlayers() {
        for (GamePlayer player : session.players()) forceLockPlayer(player.id());
    }

    public void forceLockPlayer(UUID playerId) {
        GamePlayer player = session.player(playerId);
        var missing = missingRequiredNightChoices(player);
        if (!missing.isEmpty()) {
            session.audit("night_force_skip", player.id() + ":" + missing.stream()
                .map(value -> value.definition().id()).toList());
        }
        lockPlayer(player);
    }

    public java.util.List<AbilityInstance> missingRequiredNightChoices(GamePlayer player) {
        return player.abilities().stream()
            .filter(AbilityInstance::hasUses)
            .filter(ability -> ability.definition().actionWindow() == net.methanium.veiled.game.ability.ActionWindow.NIGHT)
            .filter(ability -> ability.definition().choiceRequirement() == ChoiceRequirement.REQUIRED)
            .filter(ability -> lifePolicyAllows(player, ability.definition().ownerLifePolicy()))
            .filter(ability -> ability.definition().availabilityRule().available(
                new AbilityAvailabilityContext(session, player, ability, null)))
            .filter(ability -> !session.statuses().hasFlag(player, StatusFlag.BLOCK_ACTIVE_ABILITIES))
            .filter(ability -> !nightIntents.containsKey(ability.instanceId()))
            .toList();
    }

    public void clearSelection(UUID playerId, UUID abilityInstanceId) {
        GamePlayer player = session.player(playerId);
        if (player.nightReady()) throw new GameRuleException("Night choices are already locked");
        AbilityIntent intent = nightIntents.get(abilityInstanceId);
        if (intent == null) return;
        if (!intent.actorId().equals(playerId)) throw new GameRuleException("Ability does not belong to player");
        nightIntents.remove(abilityInstanceId);
        session.audit("ability_selection_clear", playerId + ":" + abilityInstanceId);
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
            }
            case NONE -> throw new GameRuleException("Triggered ability cannot be manually used");
        }
    }

    private void recordPublicAction(GamePlayer actor, AbilityInstance ability, AbilityTarget target) {
        if (ability.definition().actionVisibility() == net.methanium.veiled.game.ability.ActionVisibility.PUBLIC) {
            session.history().publicAction(new PublicActionRecord(session.round(), session.currentTick(), actor.id(),
                ability.definition().id(), target));
        }
    }
}
