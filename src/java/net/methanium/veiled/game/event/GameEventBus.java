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
        List<AbilityResolution> automatic = new ArrayList<>();
        for (GameEvent event : events) {
            automatic.addAll(dispatchAutomatic(event, ability -> true));
        }
        return List.copyOf(automatic);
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
                        net.methanium.veiled.game.TickMath.deadline(session.currentTick(), session.config().triggeredPromptTimeoutTicks())));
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
            case GameEvent.PlayerRevived ignored -> trigger == AbilityTrigger.ON_REVIVE;
            case GameEvent.RoleChanged ignored -> trigger == AbilityTrigger.ON_ROLE_CHANGE;
            case GameEvent.NightStep ignored -> trigger == AbilityTrigger.EACH_NIGHT;
        };
    }
}
