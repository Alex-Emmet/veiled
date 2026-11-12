package net.methanium.veiled.game.event;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.Comparator;
import java.util.function.Predicate;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.prompt.PendingAbilityPrompt;

public final class GameEventBus {
    private final GameSession session;
    private final AbilityExecutor executor;
    private long eventSequence;

    public GameEventBus(GameSession session, AbilityExecutor executor) {
        this.session = session;
        this.executor = executor;
    }

    public List<AbilityResolution> dispatchAutomatic(GameEvent event, Predicate<AbilityInstance> filter) {
        List<AbilityResolution> results = new ArrayList<>();
        for (GamePlayer player : session.playersBySeat()) {
            for (AbilityInstance ability : orderedAbilities(player)) {
                if (!filter.test(ability) || !matches(player, ability, event)
                        || ability.definition().triggerInteraction() != TriggerInteraction.AUTOMATIC
                        || !executor.canTrigger(player, ability, event)) continue;
                results.add(executor.execute(
                    new AbilityIntent(player.id(), ability.instanceId(), new AbilityTarget.NoTarget()), event));
            }
        }
        return results;
    }

    public List<AbilityResolution> dispatchAutomatic(Collection<GameEvent> events) {
        AutomaticDispatchCursor cursor = automaticCursor(List.copyOf(events));
        while (cursor.hasNext()) cursor.step();
        return cursor.completedResults();
    }

    public AutomaticDispatchCursor automaticCursor(List<GameEvent> events) {
        return new AutomaticDispatchCursor() {
            private final List<AbilityResolution> results = new ArrayList<>();
            private int eventIndex;
            private int playerIndex;
            private int abilityIndex;
            private List<GamePlayer> players = List.of();
            private List<AbilityInstance> abilities = List.of();
            private String position = "start";

            @Override
            public boolean hasNext() {
                while (eventIndex < events.size()) {
                    if (players.isEmpty()) players = session.playersBySeat();
                    while (playerIndex < players.size()) {
                        if (abilityIndex < abilities.size()) return true;
                        if (!abilities.isEmpty()) {
                            playerIndex++;
                            abilityIndex = 0;
                            abilities = List.of();
                            continue;
                        }
                        abilities = orderedAbilities(players.get(playerIndex));
                        if (!abilities.isEmpty()) return true;
                        playerIndex++;
                    }
                    eventIndex++;
                    playerIndex = 0;
                    players = List.of();
                }
                return false;
            }

            @Override
            public void step() {
                if (!hasNext()) throw new IllegalStateException("Automatic dispatch is complete");
                GameEvent event = events.get(eventIndex);
                GamePlayer player = players.get(playerIndex);
                AbilityInstance ability = abilities.get(abilityIndex++);
                position = event + ":" + player.id() + ":" + ability.definition().id() + ":" + ability.instanceId();
                if (ability.definition().triggerInteraction() == TriggerInteraction.DEFERRED
                        && matches(player, ability, event) && executor.canTrigger(player, ability, event)) {
                    var checkpoint = ability.definition().id().equals("moonchild_choice")
                        && session.phase() != net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION
                        ? net.methanium.veiled.game.choice.DeferredChoiceService.Checkpoint.NIGHT_PREPARATION
                        : net.methanium.veiled.game.choice.DeferredChoiceService.Checkpoint.CASCADE;
                    session.choices().acquire(player.id(), ability, event,
                        ability.definition().effectiveTargetSpec(new net.methanium.veiled.game.ability.TargetSpecContext(session, player, ability)),
                        net.methanium.veiled.game.choice.DeferredChoiceService.RolePolicy.RETAIN_ACQUIRED, checkpoint,
                        ability.definition().promptTimeoutPolicy(),
                        java.util.Set.of(), null, ability.definition().dysfunctionPolicy() == net.methanium.veiled.game.ability.DysfunctionPolicy.UNRELIABLE_INFORMATION
                            ? net.methanium.veiled.game.choice.DeferredChoiceService.OutcomeRelevance.INFORMATION_ONLY
                            : net.methanium.veiled.game.choice.DeferredChoiceService.OutcomeRelevance.CAN_CHANGE_OUTCOME);
                }
                if (matches(player, ability, event)
                        && ability.definition().triggerInteraction() == TriggerInteraction.AUTOMATIC
                        && executor.canTrigger(player, ability, event)) {
                    results.add(executor.execute(new AbilityIntent(player.id(), ability.instanceId(),
                        new AbilityTarget.NoTarget()), event));
                }
            }

            @Override
            public List<AbilityResolution> completedResults() {
                if (hasNext()) throw new IllegalStateException("Automatic dispatch is incomplete");
                return List.copyOf(results);
            }

            @Override
            public String position() { return position; }
        };
    }

    public List<PendingAbilityPrompt> collectPrompts(Collection<GameEvent> events) {
        List<PendingAbilityPrompt> prompts = new ArrayList<>();
        for (GameEvent event : events) {
            long sequence = eventSequence++;
            int promptSequence = 0;
            for (GamePlayer player : session.playersBySeat()) {
                for (AbilityInstance ability : orderedAbilities(player)) {
                    if (!matches(player, ability, event)
                            || ability.definition().triggerInteraction() != TriggerInteraction.PROMPTED
                            || !executor.canTrigger(player, ability, event)) continue;
                    String rawPromptId = session.matchId().value() + ":prompt:" + sequence + ":" + promptSequence++;
                    UUID promptId = UUID.nameUUIDFromBytes(rawPromptId
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    prompts.add(new PendingAbilityPrompt(promptId, player.id(), ability.instanceId(), event,
                        ability.definition().effectiveTargetSpec(
                            new net.methanium.veiled.game.ability.TargetSpecContext(session, player, ability)),
                        ability.definition().promptVisibility(),
                        net.methanium.veiled.game.TickMath.deadline(session.currentTick(), session.config().triggeredPromptTimeoutTicks()),
                        player.roleGeneration(), net.methanium.veiled.game.prompt.PromptRoute.TRIGGER_NOW));
                }
            }
        }
        return List.copyOf(prompts);
    }

    private List<AbilityInstance> orderedAbilities(GamePlayer player) {
        return player.abilities().stream()
            .sorted(Comparator.comparing((AbilityInstance ability) -> ability.definition().id())
                .thenComparing(AbilityInstance::instanceId))
            .toList();
    }

    private boolean matches(GamePlayer owner, AbilityInstance ability, GameEvent event) {
        return triggerMatches(ability.definition().trigger(), event)
            && ability.definition().eventRule().matches(session, owner, ability, event);
    }

    private boolean triggerMatches(AbilityTrigger trigger, GameEvent event) {
        return switch (event) {
            case GameEvent.GameStarted ignored -> trigger == AbilityTrigger.START_OF_GAME;
            case GameEvent.MorningStarted ignored -> trigger == AbilityTrigger.ON_MORNING;
            case GameEvent.MeetingStarted ignored -> trigger == AbilityTrigger.ON_MEETING_START;
            case GameEvent.EveningStarted ignored -> trigger == AbilityTrigger.ON_EVENING;
            case GameEvent.PlayerDied death -> trigger == AbilityTrigger.ON_DEATH;
            case GameEvent.DeathsFinalized ignored -> trigger == AbilityTrigger.ON_DEATH_BATCH;
            case GameEvent.AbilityResolved ignored -> trigger == AbilityTrigger.ON_ABILITY_RESOLVED;
            case GameEvent.EarlyEndCalled ignored -> trigger == AbilityTrigger.ON_EARLY_END_CALL;
            case GameEvent.PlayerExecuted ignored -> trigger == AbilityTrigger.ON_EXECUTION;
            case GameEvent.PlayerNominated ignored -> trigger == AbilityTrigger.ON_NOMINATION;
            case GameEvent.VoteLocked ignored -> trigger == AbilityTrigger.ON_VOTE_LOCK;
            case GameEvent.VoteProgressed ignored -> trigger == AbilityTrigger.ON_VOTE_PROGRESS;
            case GameEvent.PlayerAddedToExecutionBoard ignored -> trigger == AbilityTrigger.ON_EXECUTION_BOARD_ENTRY;
            case GameEvent.MeetingEnded ignored -> trigger == AbilityTrigger.ON_MEETING_END;
            case GameEvent.ExecutionBoardFinalized ignored -> trigger == AbilityTrigger.ON_EXECUTION_BOARD_FINALIZED;
            case GameEvent.PlayerRevived ignored -> trigger == AbilityTrigger.ON_REVIVE;
            case GameEvent.RoleChanged ignored -> trigger == AbilityTrigger.ON_ROLE_CHANGE;
            case GameEvent.NightStep ignored -> trigger == AbilityTrigger.EACH_NIGHT;
        };
    }
}
