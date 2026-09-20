package net.methanium.veiled.game.death;

public sealed interface DeathInterception permits DeathInterception.Unchanged,
        DeathInterception.Cancelled, DeathInterception.Redirected {
    record Unchanged(DeathRequest request) implements DeathInterception {}
    record Cancelled() implements DeathInterception {}
    record Redirected(DeathRequest request) implements DeathInterception {}
}
