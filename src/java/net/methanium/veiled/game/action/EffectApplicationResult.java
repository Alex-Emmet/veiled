package net.methanium.veiled.game.action;

import java.util.List;

import net.methanium.veiled.game.event.GameEvent;

public record EffectApplicationResult(List<GameEvent> producedEvents) {
    public EffectApplicationResult { producedEvents = List.copyOf(producedEvents); }
}
