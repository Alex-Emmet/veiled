package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.information.registration.RegistrationQueryScope;

public final class ResolutionContext {
    private final GameSession session;
    private final AbilityInstance ability;
    private final GameEvent event;
    private final RegistrationQueryScope registration;
    private final boolean unreliableInformation;
    private final int selectedRound;
    private final net.methanium.veiled.game.ability.AbilityTarget originalTarget;
    private final net.methanium.veiled.game.history.ActionExecutionId executionId;
    private java.util.Map<UUID, net.methanium.veiled.game.memory.RuntimeMemory> stageMemory;

    void setStageMemory(java.util.Map<UUID, net.methanium.veiled.game.memory.RuntimeMemory> memory) { stageMemory = memory; }

    public net.methanium.veiled.game.memory.RuntimeMemory roleMemory(UUID player) {
        if (stageMemory == null) return session.player(player).role().memory();
        return stageMemory.computeIfAbsent(player, id -> {
            var memory = new net.methanium.veiled.game.memory.RuntimeMemory();
            memory.copyFrom(session.player(id).role().memory());
            return memory;
        });
    }

    public ResolutionContext(
        GameSession session
    ) {
        this(session, null, null, null, false);
    }

    public ResolutionContext(
        GameSession session,
        AbilityInstance ability,
        GameEvent event
    ) {
        this(session, ability, event, null, false);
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
            boolean unreliableInformation, int selectedRound, net.methanium.veiled.game.ability.AbilityTarget originalTarget) {
        this(session, ability, event, observer, unreliableInformation, selectedRound, originalTarget, null);
    }

    public ResolutionContext(GameSession session, AbilityInstance ability, GameEvent event, UUID observer,
            boolean unreliableInformation, int selectedRound, net.methanium.veiled.game.ability.AbilityTarget originalTarget,
            net.methanium.veiled.game.history.ActionExecutionId executionId) {
        this.session = session;
        this.ability = ability;
        this.event = event;
        this.registration = session.registration().beginQuery(observer,
            ability == null || ability.definition().dysfunctionPolicy() == net.methanium.veiled.game.ability.DysfunctionPolicy.UNRELIABLE_INFORMATION
                ? net.methanium.veiled.game.information.registration.RegistrationPurpose.INFORMATION
                : net.methanium.veiled.game.information.registration.RegistrationPurpose.ABILITY_RULE);
        this.unreliableInformation = unreliableInformation;
        this.selectedRound = selectedRound;
        this.originalTarget = originalTarget;
        this.executionId = executionId;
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
    public int selectedRound() { return selectedRound; }
    public net.methanium.veiled.game.history.ActionExecutionId executionId() { return executionId; }
    public net.methanium.veiled.game.ability.AbilityTarget originalTarget() { return originalTarget; }

    public GamePlayer player(UUID id) {
        return session.player(id);
    }
}
