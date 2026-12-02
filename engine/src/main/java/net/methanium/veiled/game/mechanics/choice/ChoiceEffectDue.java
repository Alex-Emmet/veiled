package net.methanium.veiled.game.mechanics.choice;

import net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence;

public sealed interface ChoiceEffectDue {
    record AtBoundary(ChoiceBoundaryId boundary) implements ChoiceEffectDue {}
    record InCascade(CascadeId cascade) implements ChoiceEffectDue {}
    record AtOccurrence(PhaseOccurrence occurrence) implements ChoiceEffectDue {}
    record OnAcceptance() implements ChoiceEffectDue {}
}
