package net.methanium.veiled.game.history.information;

import java.util.UUID;

public record ObserverRegistrationSnapshot(UUID observer, RegistrationSnapshot registration) implements net.methanium.veiled.game.history.HistoryFact {}
