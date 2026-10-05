package net.methanium.veiled.game.history;

import java.util.UUID;

public record ObserverRegistrationSnapshot(UUID observer, RegistrationSnapshot registration) {}
