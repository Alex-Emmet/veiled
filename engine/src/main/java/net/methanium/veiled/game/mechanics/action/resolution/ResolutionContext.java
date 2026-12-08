package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationQueryScope;

public final class ResolutionContext {
    private final GameSession session;
    private final AbilityInstance ability;
    private final GameEvent event;
    private final RegistrationQueryScope registration;
    private final boolean unreliableInformation;
    private final EvaluationMode evaluationMode;
    private final int selectedRound;
    private final net.methanium.veiled.game.mechanics.ability.target.AbilityTarget originalTarget;
    private final net.methanium.veiled.game.history.action.ActionExecutionId executionId;
    private final java.util.Optional<net.methanium.veiled.game.mechanics.death.life.LifeBoundary> ownerLife;
    private GamePlayer replacement;
    private net.methanium.veiled.game.session.random.GameRandom random;
    private java.util.Map<UUID, net.methanium.veiled.game.knowledge.memory.RuntimeMemory> stageMemory;

    void setStageMemory(java.util.Map<UUID, net.methanium.veiled.game.knowledge.memory.RuntimeMemory> memory) { stageMemory = memory; }

    public net.methanium.veiled.game.knowledge.memory.RuntimeMemory roleMemory(UUID player) {
        if (stageMemory == null) return session.player(player).role().memory();
        return stageMemory.computeIfAbsent(player, id -> {
            var memory = new net.methanium.veiled.game.knowledge.memory.RuntimeMemory();
            memory.copyFrom(session.player(id).role().memory());
            return memory;
        });
    }

    public ResolutionContext(
        GameSession session
    ) {
        this(session, null, (GameEvent) null, null, false);
    }

    public ResolutionContext(
        GameSession session,
        AbilityInstance ability,
        GameEvent event
    ) {
        this(session, ability, event, null, false);
    }

    public ResolutionContext(GameSession session, AbilityInstance ability, GameEvent event,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife) {
        this(session, ability, event, null, false, session.round(), null, null, ownerLife);
    }

    public ResolutionContext(GameSession session, AbilityInstance ability, GameEvent event, UUID observer) {
        this(session, ability, event, observer, false);
    }

    public ResolutionContext(GameSession session, AbilityInstance ability, GameEvent event, UUID observer,
            boolean unreliableInformation) {
        this(session, ability, event, observer, unreliableInformation, session.round());
    }

    public ResolutionContext(GameSession session, AbilityInstance ability, GameEvent event, UUID observer,
            boolean unreliableInformation, int selectedRound) {
        this(session, ability, event, observer, unreliableInformation, selectedRound, null);
    }

    public ResolutionContext(GameSession session, AbilityInstance ability, GameEvent event, UUID observer,
            boolean unreliableInformation, int selectedRound, net.methanium.veiled.game.mechanics.ability.target.AbilityTarget originalTarget) {
        this(session, ability, event, observer, unreliableInformation, selectedRound, originalTarget, null);
    }

    public ResolutionContext(GameSession session, AbilityInstance ability, GameEvent event, UUID observer,
            boolean unreliableInformation, int selectedRound, net.methanium.veiled.game.mechanics.ability.target.AbilityTarget originalTarget,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        this(session, ability, event, observer, unreliableInformation, selectedRound, originalTarget, executionId, java.util.Optional.empty(), EvaluationMode.GAMEPLAY);
    }

    public ResolutionContext(GameSession session, AbilityInstance ability, GameEvent event, UUID observer,
            boolean unreliableInformation, int selectedRound, net.methanium.veiled.game.mechanics.ability.target.AbilityTarget originalTarget,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife) {
        this(session, ability, event, observer, unreliableInformation, selectedRound, originalTarget, executionId,
            java.util.Optional.of(ownerLife), EvaluationMode.GAMEPLAY);
    }

    ResolutionContext(GameSession session, AbilityInstance ability, GameEvent event, UUID observer,
            boolean unreliableInformation, int selectedRound, net.methanium.veiled.game.mechanics.ability.target.AbilityTarget originalTarget,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId,
            java.util.Optional<net.methanium.veiled.game.mechanics.death.life.LifeBoundary> ownerLife, EvaluationMode evaluationMode) {
        this.ownerLife = ownerLife;
        this.evaluationMode = evaluationMode;
        this.session = session;
        this.ability = ability;
        this.event = event;
        this.registration = session.registration().beginQuery(observer,
            ability == null || ability.definition().dysfunctionPolicy() == net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNRELIABLE_INFORMATION
                ? net.methanium.veiled.game.knowledge.information.registration.RegistrationPurpose.INFORMATION
                : net.methanium.veiled.game.knowledge.information.registration.RegistrationPurpose.ABILITY_RULE);
        this.unreliableInformation = unreliableInformation;
        this.selectedRound = selectedRound;
        this.originalTarget = originalTarget;
        this.executionId = executionId;
    }

    public ResolutionContext borrowedReading(AbilityInstance ability, GameEvent event, UUID observer, boolean unreliable) {
        return new ResolutionContext(session, ability, event, observer, unreliable, selectedRound, null, null, ownerLife, evaluationMode);
    }

    public ResolutionContext(GameSession session, AbilityInstance ability, GamePlayer replacement,
            net.methanium.veiled.game.session.random.GameRandom random, boolean unreliableInformation,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife) {
        this.ownerLife = java.util.Optional.of(ownerLife);
        this.evaluationMode = EvaluationMode.GAMEPLAY;
        this.session = session;
        this.ability = ability;
        this.event = new GameEvent.GameStarted();
        this.registration = session.registration().beginAcquisitionQuery(replacement.id(), replacement, random);
        this.unreliableInformation = unreliableInformation;
        this.selectedRound = session.round();
        this.originalTarget = null;
        this.executionId = null;
        this.replacement = replacement;
        this.random = random;
    }

    public net.methanium.veiled.game.session.random.GameRandom random() { return random == null ? session.random() : random; }

    public net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife() {
        return ownerLife.orElseThrow(() -> new IllegalStateException("Resolution context has no owner life"));
    }

    public GameSession session() {
        return session;
    }

    public AbilityInstance ability() {
        return ability;
    }

    public GameEvent event() {
        return event;
    }

    public RegistrationQueryScope registration() { return registration; }
    public boolean unreliableInformation() { return unreliableInformation; }
    public EvaluationMode evaluationMode() { return evaluationMode; }
    public int selectedRound() { return selectedRound; }
    public net.methanium.veiled.game.history.action.ActionExecutionId executionId() { return executionId; }
    public net.methanium.veiled.game.mechanics.ability.target.AbilityTarget originalTarget() { return originalTarget; }

    public GamePlayer player(UUID id) {
        return replacement != null && replacement.id().equals(id) ? replacement : session.player(id);
    }
}
