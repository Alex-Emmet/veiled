package net.methanium.veiled.game.death;

public sealed interface DeathInterception permits DeathInterception.Unchanged,
        DeathInterception.Cancelled, DeathInterception.Protected, DeathInterception.Redirected, DeathInterception.Deferred, DeathInterception.PreventedFirst {
    record Unchanged(DeathRequest request) implements DeathInterception {}
    record Cancelled() implements DeathInterception {}
    record Protected() implements DeathInterception {}
    record Redirected(DeathRequest request) implements DeathInterception {}
    record PreventedFirst(DeathRequest remainder) implements DeathInterception {}
    record Deferred(net.methanium.veiled.game.schedule.ScheduledDeath commitment, DeathRequest remainder) implements DeathInterception {}
}
