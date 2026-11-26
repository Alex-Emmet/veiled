package net.methanium.veiled.presentation.journal.storage;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

sealed interface JournalWork permits JournalIntroduction, JournalWork.Events {
    record Events(CommittedHistoryBatch batch) implements JournalWork {}
}
