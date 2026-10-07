package net.methanium.veiled.game.action;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Comparator;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;

public final class NightResolver {
    private final GameSession session;
    private final AbilityExecutor executor;
    private Map<UUID, AbilityIntent> intents = Map.of();
    private Map<UUID, AbilityInstance> lockedAbilities = Map.of();
    private int stepIndex;
    private boolean started;
    private boolean complete;
    private NightResolutionState state = NightResolutionState.IDLE;

    private static final List<ResolutionStep> STEPS = List.of(
        ResolutionStep.INFORMATION_MODIFIERS,
        ResolutionStep.CONTROL,
        ResolutionStep.PROTECTION_AND_LETHAL,
        ResolutionStep.POST_LETHAL,
        ResolutionStep.NIGHT_END,
        ResolutionStep.INFORMATION
    );

    public NightResolver(GameSession session, AbilityExecutor executor, EffectResolver effects) {
        this.session = session;
        this.executor = executor;
    }

    public void resolve(Map<UUID, AbilityIntent> intents) {
        begin(intents);
        while (!complete && !session.prompts().hasPending()) {
            int previousStep = stepIndex;
            NightResolutionState previousState = state;
            tick(session.currentTick());
            if (!complete && !session.prompts().hasPending()
                    && previousStep == stepIndex && previousState == state) break;
        }
    }

    public void begin(Map<UUID, AbilityIntent> intents) {
        this.intents = Map.copyOf(intents);
        this.lockedAbilities = intents.values().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
            AbilityIntent::abilityInstanceId,
            intent -> session.findAbility(session.player(intent.actorId()), intent.abilityInstanceId())));
        stepIndex = 0;
        started = true;
        complete = false;
        state = NightResolutionState.INFORMATION_MODIFIERS;
    }

    public void tick(long currentTick) {
        if (!started || complete) return;
        if (session.prompts().hasPending() || session.resolution().blocked()) return;
        if (state == NightResolutionState.DEATH_EFFECTS) {
            session.resolution().pump();
            if (!session.resolution().stable()) return;
            state = nextState();
        }
        if (beforeInformationBoundary()) {
            if (!session.resolution().stable()) return;
            if (finishIfTerminal()) return;
        }
        if (stepIndex >= STEPS.size()) {
            state = NightResolutionState.COMPLETE;
            complete = true;
            return;
        }
        ResolutionStep step = STEPS.get(stepIndex++);
        state = stateFor(step);
        List<AbilityResolution> results = resolveStepSnapshot(step, intents);
        session.applyAbilityResolutions(results,
            step == ResolutionStep.PROTECTION_AND_LETHAL ? DeathCause.NIGHT_KILL : DeathCause.ABILITY);
        if (step == ResolutionStep.PROTECTION_AND_LETHAL) {
            state = NightResolutionState.DEATH_EFFECTS;
            return;
        }
        if (session.prompts().hasPending()) return;
        complete = stepIndex >= STEPS.size();
        if (complete) state = NightResolutionState.COMPLETE;
    }

    private boolean beforeInformationBoundary() {
        return stepIndex < STEPS.size()
            && STEPS.get(stepIndex) == ResolutionStep.INFORMATION;
    }

    private NightResolutionState nextState() {
        if (stepIndex >= STEPS.size()) return NightResolutionState.COMPLETE;
        return stateFor(STEPS.get(stepIndex));
    }

    private boolean finishIfTerminal() {
        if (session.outcome() == null && !session.checkWinConditions()) return false;
        complete = true;
        state = NightResolutionState.COMPLETE;
        return true;
    }

    private NightResolutionState stateFor(ResolutionStep step) {
        return switch (step) {
            case INFORMATION_MODIFIERS -> NightResolutionState.INFORMATION_MODIFIERS;
            case CONTROL -> NightResolutionState.CONTROL;
            case PROTECTION_AND_LETHAL -> NightResolutionState.LETHAL;
            case DEATH_EFFECTS -> NightResolutionState.DEATH_EFFECTS;
            case POST_LETHAL -> NightResolutionState.POST_LETHAL;
            case NIGHT_END -> NightResolutionState.NIGHT_END;
            case INFORMATION -> NightResolutionState.INFORMATION;
        };
    }

    public boolean started() { return started; }
    public boolean complete() { return complete; }
    public NightResolutionState state() { return state; }
    public void reset() {
        started = false;
        complete = false;
        state = NightResolutionState.IDLE;
        intents = Map.of();
        lockedAbilities = Map.of();
        stepIndex = 0;
    }

    private List<AbilityResolution> resolveStepSnapshot(ResolutionStep step, Map<UUID, AbilityIntent> intents) {
        List<AbilityResolution> results = new ArrayList<>();
        for (AbilityIntent intent : orderedIntents(intents)) {
            GamePlayer actor = session.player(intent.actorId());
            AbilityInstance ability = lockedAbilities.get(intent.abilityInstanceId());
            if (!actor.abilities().contains(ability)) continue;
            AbilityDefinition definition = ability.definition();
            if (definition.resolutionStep() != step) continue;
            if (!actor.alive() && definition.pendingDeathPolicy() == PendingActionDeathPolicy.CANCEL_ON_DEATH) continue;
            results.add(executor.executePending(intent));
        }
        results.addAll(session.events().dispatchAutomatic(new GameEvent.NightStep(session.round(), step),
            ability -> ability.definition().resolutionStep() == step));
        return results;
    }

    private List<AbilityIntent> orderedIntents(Map<UUID, AbilityIntent> intents) {
        return intents.values().stream()
            .sorted(Comparator.comparingInt((AbilityIntent intent) -> session.player(intent.actorId()).seatIndex())
                .thenComparing(intent -> lockedAbilities.get(intent.abilityInstanceId())
                    .definition().id())
                .thenComparing(AbilityIntent::abilityInstanceId))
            .toList();
    }
}
