package net.methanium.veiled.game.history;

public record RecordedFact<T>(long id, FactContext context, T value) {}
