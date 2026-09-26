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
    public record NightBlocker(UUID playerId, boolean connected, List<String> unresolvedRequired,
            List<String> unresolvedOptional) {}
    private final GameSession session;
    private final AbilityExecutor executor;
    private final EffectResolver effects;
    private final Map<UUID, AbilityIntent> nightIntents = new HashMap<>();
    private final Map<UUID, AbilityTarget> completedImmediateNightSelections = new HashMap<>();
    private final Set<UUID> readyPlayers = new HashSet<>();
    private final Set<UUID> finalizedPlayers = new HashSet<>();
    private final Set<UUID> selectionConsumption = new HashSet<>();
    private final Set<UUID> passedNightAbilities = new HashSet<>();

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
        AbilityIntent pending = nightIntents.get(abilityInstanceId);
        boolean editing = pending != null && pending.actorId().equals(playerId)
            && selectionConsumption.contains(abilityInstanceId)
            && ability.definition().consumptionTiming() == ConsumptionTiming.ON_SELECTION
            && ability.definition().actionWindow() == ActionWindow.NIGHT;
        validateUse(player, ability, target, editing);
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

    private void finalizePlayer(GamePlayer player) {
        if (!finalizedPlayers.add(player.id())) return;
        for (AbilityInstance ability : player.abilities()) {
            AbilityTarget target = selectedTarget(player.id(), ability.instanceId());
            if (target != null) {
                session.ledger().abilityDecision(session.factContext(), new net.methanium.veiled.game.history.AbilityDecisionRecord(
                    player.id(), ability.instanceId(), ability.definition().id(),
                    net.methanium.veiled.game.history.AbilityDecisionRecord.DecisionKind.SELECTED, target));
                if (session.journal() != null) session.journal().abilityChoice(player.id(), ability.definition().id(), target);
            } else if (passedNightAbilities.contains(ability.instanceId())) {
                session.ledger().abilityDecision(session.factContext(), new net.methanium.veiled.game.history.AbilityDecisionRecord(
                    player.id(), ability.instanceId(), ability.definition().id(),
                    net.methanium.veiled.game.history.AbilityDecisionRecord.DecisionKind.PASSED, null));
            }
            AbilityIntent intent = nightIntents.get(ability.instanceId());
            if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_LOCK) {
                if (intent != null) ability.consume();
            }
            if (intent != null) recordPublicAction(player, ability, intent.target());
        }
        session.audit("night_lock", player.id().toString());
    }

    public Map<UUID, AbilityIntent> lockAllAndSnapshot() {
        if (!allNightReady()) {
            throw new IllegalStateException("Cannot lock night before all players are ready");
        }
        if (!allNightDecisionsResolved()) {
            throw new IllegalStateException("Cannot lock night with unresolved decisions");
        }
        for (GamePlayer player : session.players()) finalizePlayer(player);
        return Map.copyOf(nightIntents);
    }

    public void beginNight() {
        nightIntents.clear();
        completedImmediateNightSelections.clear();
        readyPlayers.clear();
        finalizedPlayers.clear();
        selectionConsumption.clear();
        passedNightAbilities.clear();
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
        return readyPlayers.contains(player);
    }

    public NightDecisionState nightDecisionState(GamePlayer player, AbilityInstance ability) {
        AbilityIntent selected = nightIntents.get(ability.instanceId());
        if (selected != null && selected.actorId().equals(player.id())) return NightDecisionState.SELECTED;
        if (completedImmediateNightSelections.containsKey(ability.instanceId())) return NightDecisionState.SELECTED;
        if (passedNightAbilities.contains(ability.instanceId())) return NightDecisionState.PASSED;
        if (!nightDecisionApplies(player, ability) && !selectionConsumption.contains(ability.instanceId()))
            return NightDecisionState.NOT_APPLICABLE;
        return NightDecisionState.UNRESOLVED;
    }

    public boolean nightComplete(GamePlayer player) {
        return player.abilities().stream()
            .map(ability -> nightDecisionState(player, ability))
            .noneMatch(state -> state == NightDecisionState.UNRESOLVED);
    }

    public boolean allNightDecisionsResolved() {
        return session.players().stream().allMatch(this::nightComplete);
    }

    public boolean nightReady(UUID playerId) {
        return readyPlayers.contains(playerId);
    }

    public boolean allNightReady() {
        return session.players().stream().allMatch(player -> readyPlayers.contains(player.id()) && nightComplete(player));
    }

    public List<UUID> revalidateReadyPlayers() {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) return List.of();
        List<UUID> invalidated = new java.util.ArrayList<>();
        for (UUID playerId : List.copyOf(readyPlayers)) {
            if (nightComplete(session.player(playerId))) continue;
            readyPlayers.remove(playerId);
            invalidated.add(playerId);
            session.audit("night_ready_invalidated", playerId.toString());
        }
        return List.copyOf(invalidated);
    }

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

    public boolean canBecomeNightReady(GamePlayer player) {
        return session.phase() == MatchPhase.NIGHT_SELECTION
            && !nightReady(player.id())
            && unresolvedRequiredNightAbilities(player).isEmpty();
    }

    public void setNightReady(UUID playerId, boolean ready) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) {
            throw new GameRuleException("Not during night selection");
        }
        GamePlayer player = session.player(playerId);
        if (!ready) {
            if (readyPlayers.remove(playerId)) session.audit("night_unready", playerId.toString());
            return;
        }
        if (readyPlayers.contains(playerId)) return;
        List<AbilityInstance> unresolvedRequired = unresolvedRequiredNightAbilities(player);
        if (!unresolvedRequired.isEmpty()) {
            String abilities = unresolvedRequired.stream().map(ability -> ability.definition().id())
                .sorted().collect(java.util.stream.Collectors.joining(", "));
            throw new GameRuleException("Required night choices remain: " + abilities);
        }
        for (AbilityInstance ability : unresolvedOptionalNightAbilities(player)) {
            passedNightAbilities.add(ability.instanceId());
            session.audit("night_ready_auto_pass", playerId + ":" + ability.definition().id());
        }
        readyPlayers.add(playerId);
        session.audit("night_ready", playerId.toString());
    }

    public int forceReadyAll() {
        int changed = 0;
        for (GamePlayer player : session.players()) if (readyPlayers.add(player.id())) changed++;
        return changed;
    }

    public List<NightBlocker> nightBlockers() {
        return session.players().stream().filter(player -> !nightReady(player.id()) || !nightComplete(player)).map(player -> new NightBlocker(
            player.id(), player.connected(),
            unresolvedRequiredNightAbilities(player).stream().map(ability -> ability.definition().id()).sorted().toList(),
            unresolvedOptionalNightAbilities(player).stream().map(ability -> ability.definition().id()).sorted().toList()
        )).toList();
    }

    public void passNightAbility(UUID playerId, UUID abilityInstanceId) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) {
            throw new GameRuleException("Not during night selection");
        }
        GamePlayer player = session.player(playerId);
        if (selectionLocked(playerId)) throw new GameRuleException("Night choices are already locked");
        AbilityInstance ability = session.findAbility(player, abilityInstanceId);
        if (!nightDecisionApplies(player, ability) && !nightIntents.containsKey(abilityInstanceId)
                && !selectionConsumption.contains(abilityInstanceId)) {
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

    public int forceResolveNightDecisions() {
        int forced = 0;
        for (GamePlayer player : session.players()) {
            for (AbilityInstance ability : player.abilities()) {
                if (nightDecisionState(player, ability) != NightDecisionState.UNRESOLVED) continue;
                passedNightAbilities.add(ability.instanceId());
                session.audit("night_force_skip", player.id() + ":" + ability.definition().id());
                forced++;
            }
        }
        return forced;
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

    private void validateUse(GamePlayer player, AbilityInstance ability, AbilityTarget target, boolean editing) {
        AbilityDefinition definition = ability.definition();
        if (!editing && !ability.hasUses()) throw new GameRuleException("No uses remaining");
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
        if (definition.actionWindow() == ActionWindow.NIGHT
                && definition.resolutionTiming() == ResolutionTiming.IMMEDIATE
                && completedImmediateNightSelections.containsKey(ability.instanceId())) {
            throw new GameRuleException("Night action has already been used this night");
        }
    }

    private void recordPublicAction(GamePlayer actor, AbilityInstance ability, AbilityTarget target) {
        if (ability.definition().actionVisibility() == net.methanium.veiled.game.ability.ActionVisibility.PUBLIC) {
            session.ledger().publicAction(session.factContext(), new PublicActionRecord(session.round(), session.currentTick(), actor.id(),
                ability.definition().id(), target));
        }
    }
}
