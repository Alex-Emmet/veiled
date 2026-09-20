package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;

public final class ResolutionContext {
    private final GameSession session;
    private final AbilityInstance ability;
    private final GameEvent event;

    public ResolutionContext(
        GameSession session
    ) {
        this(session, null, null);
    }

    public ResolutionContext(
        GameSession session,
        AbilityInstance ability,
        GameEvent event
    ) {
        this.session = session;
        this.ability = ability;
        this.event = event;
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

    public GamePlayer player(UUID id) {
        return session.player(id);
    }
}
