package net.methanium.veiled.server.setup;

import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record LobbyRosterDocument(UUID commitId, long preferenceRevision, UUID operationId,
        String operationDigest, List<WaitingRoster.Entry> preferences) {
    public LobbyRosterDocument {
        Objects.requireNonNull(commitId);
        Objects.requireNonNull(operationId);
        PackagePaths.requireHash(operationDigest);
        if (preferenceRevision < 0) throw new IllegalArgumentException("Negative preference revision");
        preferences = List.copyOf(preferences);
        WaitingRoster.validateEntries(preferences);
        if (preferences.stream().anyMatch(entry -> entry.state() == JoinState.UNDECIDED)) {
            throw new IllegalArgumentException("Automatic participation has no explicit preference");
        }
    }
}
