package net.methanium.veiled.game.mechanics.death.rules;

import net.methanium.veiled.game.mechanics.death.model.*;

public sealed interface DeathInterception permits DeathInterception.Unchanged,
        DeathInterception.Cancelled, DeathInterception.Protected, DeathInterception.Redirected, DeathInterception.Deferred, DeathInterception.PreventedFirst {
    record Unchanged(DeathRequest request) implements DeathInterception {}
    record Cancelled() implements DeathInterception {}
    record Protected() implements DeathInterception {}
    record Redirected(DeathRequest request) implements DeathInterception {}
    record PreventedFirst(DeathRequest remainder) implements DeathInterception {}
    record Deferred(net.methanium.veiled.game.mechanics.schedule.ScheduledDeath commitment, DeathRequest remainder) implements DeathInterception {}
}
