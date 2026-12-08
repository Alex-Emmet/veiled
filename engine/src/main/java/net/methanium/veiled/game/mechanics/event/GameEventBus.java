package net.methanium.veiled.game.mechanics.event;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.Comparator;
import java.util.function.Predicate;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.EvaluationMode;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;

public final class GameEventBus {
    private final GameSession session;
    private final AbilityExecutor executor;
    private long eventSequence;

    public GameEventBus(GameSession session, AbilityExecutor executor) {
        this.session = session;
        this.executor = executor;
    }

    public List<AbilityResolution> dispatchAutomatic(Collection<GameEvent> events) {
        AutomaticDispatchCursor cursor = automaticCursor(List.copyOf(events));
        while (cursor.hasNext()) cursor.step();
        return cursor.completedResults();
    }

    public AutomaticDispatchCursor automaticCursor(List<GameEvent> events) {
        return automaticCursor(events, ability -> true, true);
    }

    public AutomaticDispatchCursor automaticCursor(List<GameEvent> events, Predicate<AbilityInstance> filter, boolean acquireDeferred) {
        return automaticCursor(events, filter, acquireDeferred, AbilityExecutor.EvaluationPass.GAMEPLAY);
    }

    public AutomaticDispatchCursor automaticCursor(List<GameEvent> events, Predicate<AbilityInstance> filter,
            boolean acquireDeferred, AbilityExecutor.EvaluationPass pass) {
        if (acquireDeferred && pass.mode() == EvaluationMode.TERMINAL_INFORMATION)
            throw new IllegalArgumentException("Terminal dispatch cannot acquire deferred choices");
        return new AutomaticDispatchCursor() {
            private final List<AbilityResolution> results = new ArrayList<>();
            private int eventIndex;
            private int playerIndex;
            private int abilityIndex;
            private List<GamePlayer> players = List.of();
            private List<AbilityInstance> abilities = List.of();
            private String position = "start";
            private net.methanium.veiled.game.mechanics.resolution.ExactWork<AbilityResolution> evaluation;

            @Override
            public boolean hasNext() {
                if (evaluation != null) return true;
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
            public boolean evaluating() { return evaluation != null; }

            @Override
            public boolean advance(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
                if (evaluation == null) beginCandidate();
                if (evaluation == null) return true;
                if (!evaluation.advance(budget)) return false;
                results.add(evaluation.completedValue());
                evaluation = null;
                return true;
            }

            @Override
            public void cancel() {
                if (evaluation != null) evaluation.cancel();
            }

            private void beginCandidate() {
                if (!hasNext()) throw new IllegalStateException("Automatic dispatch is complete");
                GameEvent event = events.get(eventIndex);
                GamePlayer player = players.get(playerIndex);
                AbilityInstance ability = abilities.get(abilityIndex++);
                position = event + ":" + player.id() + ":" + ability.definition().id() + ":" + ability.instanceId();
                if (acquireDeferred && filter.test(ability) && ability.definition().triggerInteraction() == TriggerInteraction.DEFERRED
                        && matches(player, ability, event) && executor.canTrigger(player, ability, event)) {
                    var checkpoint = ability.definition().deferredCheckpointPolicy().checkpoint(session.phase());
                    session.choices().acquire(player.id(), ability, event,
                        ability.definition().effectiveTargetSpec(new net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext(session, player, ability)),
                        net.methanium.veiled.game.mechanics.choice.DeferredChoiceService.RolePolicy.RETAIN_ACQUIRED, checkpoint,
                        ability.definition().promptTimeoutPolicy(),
                        java.util.Set.of(), null, ability.definition().dysfunctionPolicy() == net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNRELIABLE_INFORMATION
                            ? net.methanium.veiled.game.mechanics.choice.DeferredChoiceService.OutcomeRelevance.INFORMATION_ONLY
                            : net.methanium.veiled.game.mechanics.choice.DeferredChoiceService.OutcomeRelevance.CAN_CHANGE_OUTCOME);
                }
                if (filter.test(ability) && matches(player, ability, event)
                        && ability.definition().triggerInteraction() == TriggerInteraction.AUTOMATIC
                        && executor.canTrigger(player, ability, event)) {
                    evaluation = executor.beginInPass(new AbilityIntent(player.id(), ability.instanceId(),
                        new AbilityTarget.NoTarget()), event, pass);
                }
            }

            @Override
            public List<AbilityResolution> completedResults() {
                if (hasNext()) throw new IllegalStateException("Automatic dispatch is incomplete");
                return List.copyOf(results);
            }

            @Override public List<AbilityResolution> evaluatedResults() { return List.copyOf(results); }

            @Override
            public String position() { return position; }
        };
    }

    public List<PendingAbilityPrompt> collectPrompts(Collection<GameEvent> events) {
        var cursor = promptCursor(List.copyOf(events));
        while (cursor.hasNext()) cursor.step();
        return cursor.completedPrompts();
    }

    public PromptDiscoveryCursor promptCursor(List<GameEvent> events) {
        return new PromptDiscoveryCursor() {
            private final List<PendingAbilityPrompt> prompts = new ArrayList<>();
            private final List<GamePlayer> players = session.playersBySeat();
            private int eventIndex, playerIndex, abilityIndex, promptSequence;
            private long sequence;
            private boolean entered;
            private List<AbilityInstance> abilities = List.of();
            @Override public boolean hasNext() {
                while (eventIndex < events.size()) {
                    if (!entered) { sequence = eventSequence++; promptSequence = 0; entered = true; }
                    while (playerIndex < players.size()) {
                        if (abilityIndex < abilities.size()) return true;
                        if (!abilities.isEmpty()) { playerIndex++; abilityIndex = 0; abilities = List.of(); continue; }
                        abilities = orderedAbilities(players.get(playerIndex));
                        if (!abilities.isEmpty()) return true;
                        playerIndex++;
                    }
                    eventIndex++; playerIndex = 0; entered = false;
                }
                return false;
            }
            @Override public void step() {
                if (!hasNext()) throw new IllegalStateException("Prompt discovery complete");
                var event = events.get(eventIndex);
                var player = players.get(playerIndex);
                var ability = abilities.get(abilityIndex++);
                    if (!matches(player, ability, event)
                            || ability.definition().triggerInteraction() != TriggerInteraction.PROMPTED
                            || !executor.canTrigger(player, ability, event)) return;
                    String rawPromptId = session.matchId().value() + ":prompt:" + sequence + ":" + promptSequence++;
                    UUID promptId = UUID.nameUUIDFromBytes(rawPromptId
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    prompts.add(new PendingAbilityPrompt(promptId, player.id(), ability.instanceId(), event,
                        ability.definition().effectiveTargetSpec(
                            new net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext(session, player, ability)),
                        ability.definition().promptVisibility(),
                        0,
                        player.roleGeneration(), net.methanium.veiled.game.mechanics.prompt.PromptRoute.TRIGGER_NOW));
            }
            @Override public List<PendingAbilityPrompt> completedPrompts() {
                if (hasNext()) throw new IllegalStateException("Prompt discovery incomplete");
                long deadline = net.methanium.veiled.game.session.random.TickMath.deadline(session.currentTick(), session.config().triggeredPromptTimeoutTicks());
                return prompts.stream().map(prompt -> new PendingAbilityPrompt(prompt.promptId(), prompt.player(),
                    prompt.abilityInstance(), prompt.trigger(), prompt.targetSpec(), prompt.visibility(), deadline,
                    prompt.ownerRoleGeneration(), prompt.route())).toList();
            }
        };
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
