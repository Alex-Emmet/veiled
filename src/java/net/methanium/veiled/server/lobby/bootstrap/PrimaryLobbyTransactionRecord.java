package net.methanium.veiled.server.lobby.bootstrap;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.Journal;

record PrimaryLobbyTransactionRecord(UUID saveOwnerId, long revision, Journal progress,
        BackupLocation backupLocation, CleanupState cleanupState) {
    enum BackupLocation { MIGRATION_ORIGINAL, TRANSACTION_BACKUP }
    enum CleanupState { RETAINED, CLEANUP_INTENT, CLEANUP_COMPLETE }

    PrimaryLobbyTransactionRecord {
        Objects.requireNonNull(progress);
        Objects.requireNonNull(cleanupState);
        if (revision < 0 || !progress.candidate().saveOwnerId().equals(saveOwnerId)
                || backupLocation != location(progress)
                || cleanupState != CleanupState.RETAINED && !progress.terminal()) {
            throw new IllegalArgumentException("Invalid primary lobby transaction record");
        }
    }

    static PrimaryLobbyTransactionRecord create(Journal progress) {
        return new PrimaryLobbyTransactionRecord(progress.candidate().saveOwnerId(), 0, progress,
            location(progress), CleanupState.RETAINED);
    }

    PrimaryLobbyTransactionRecord update(Journal next, CleanupState cleanup) {
        return new PrimaryLobbyTransactionRecord(saveOwnerId, Math.incrementExact(revision), next, backupLocation, cleanup);
    }

    private static BackupLocation location(Journal progress) {
        return progress.previous() == null ? BackupLocation.MIGRATION_ORIGINAL : BackupLocation.TRANSACTION_BACKUP;
    }
}
