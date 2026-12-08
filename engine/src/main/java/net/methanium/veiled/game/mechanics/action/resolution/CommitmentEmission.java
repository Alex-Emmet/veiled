package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.mechanics.action.effect.meeting.BoardVetoEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.BorrowAbilityEffect;

sealed interface CommitmentEmission {
    sealed interface Fact extends CommitmentEmission {
        HistoryFact value();
    }

    record Evidence(PassiveEvidenceFact value) implements Fact {}
    record Rule(RuleCommitmentFact value) implements Fact {}
    record Unclassified(HistoryFact value) implements Fact {}
    record Borrow(BorrowAbilityEffect effect) implements CommitmentEmission {}
    record Veto(BoardVetoEffect effect) implements CommitmentEmission {}
}
