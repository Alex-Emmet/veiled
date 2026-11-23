package net.methanium.veiled.game.mechanics.choice;

public sealed interface ChoiceInputClose {
    record AtBoundary(ChoiceBoundaryId boundary) implements ChoiceInputClose {}
    record AtDeadline(ChoiceBoundaryId window, long tick) implements ChoiceInputClose {}
}
