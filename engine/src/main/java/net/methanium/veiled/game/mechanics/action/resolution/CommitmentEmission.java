package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.mechanics.action.effect.meeting.BoardVetoEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.BorrowAbilityEffect;

sealed interface CommitmentEmission {
    record Fact(net.methanium.veiled.game.history.HistoryFact value) implements CommitmentEmission {}
    record Borrow(BorrowAbilityEffect effect) implements CommitmentEmission {}
    record Veto(BoardVetoEffect effect) implements CommitmentEmission {}
}
