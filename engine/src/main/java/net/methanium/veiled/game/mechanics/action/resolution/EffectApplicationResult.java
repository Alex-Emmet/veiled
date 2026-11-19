package net.methanium.veiled.game.mechanics.action.resolution;

import java.util.List;

import net.methanium.veiled.game.mechanics.event.GameEvent;

public record EffectApplicationResult(List<GameEvent> producedEvents) {
    public EffectApplicationResult { producedEvents = List.copyOf(producedEvents); }
}
