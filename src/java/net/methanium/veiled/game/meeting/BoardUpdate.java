package net.methanium.veiled.game.meeting;

public sealed interface BoardUpdate permits BoardUpdate.Rejected, BoardUpdate.Added, BoardUpdate.Replaced {
    record Rejected() implements BoardUpdate {}
    record Added(BoardEntry entry) implements BoardUpdate {}
    record Replaced(BoardEntry removed, BoardEntry added) implements BoardUpdate {}
}
