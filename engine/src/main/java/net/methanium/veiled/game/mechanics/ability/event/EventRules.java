package net.methanium.veiled.game.mechanics.ability.event;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.event.GameEvent;

public final class EventRules {
    private EventRules() {}

    public static final EventRule ANY = (session, owner, ability, event) -> true;

    public static final EventRule OWNER_DEATH = (session, owner, ability, event) ->
        event instanceof GameEvent.PlayerDied death && death.player().equals(owner.id());

    public static final EventRule OWNER_EXECUTION = (session, owner, ability, event) ->
        event instanceof GameEvent.PlayerExecuted resolved && resolved.execution().player().equals(owner.id());

    public static final EventRule OWNER_NOMINATED = (session, owner, ability, event) ->
        event instanceof GameEvent.PlayerNominated nomination
            && nomination.nominee().equals(owner.id());

    public static EventRule defaultFor(AbilityTrigger trigger) {
        return switch (trigger) {
            case ON_DEATH -> OWNER_DEATH;
            case ON_EXECUTION -> OWNER_EXECUTION;
            case ON_REVIVE -> (session, owner, ability, event) ->
                event instanceof GameEvent.PlayerRevived revived && revived.player().equals(owner.id());
            case ON_ROLE_CHANGE -> (session, owner, ability, event) ->
                event instanceof GameEvent.RoleChanged changed && changed.player().equals(owner.id());
            default -> ANY;
        };
    }
}
