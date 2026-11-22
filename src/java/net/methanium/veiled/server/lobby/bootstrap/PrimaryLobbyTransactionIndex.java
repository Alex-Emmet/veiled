package net.methanium.veiled.server.lobby.bootstrap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

record PrimaryLobbyTransactionIndex(UUID saveOwnerId, UUID indexId, UUID migrationEpoch,
        long revision, UUID activeInstallationId, List<UUID> knownInstallationIds) {
    private static final int MAX_TRANSACTIONS = 500;

    PrimaryLobbyTransactionIndex {
        Objects.requireNonNull(saveOwnerId);
        Objects.requireNonNull(indexId);
        Objects.requireNonNull(migrationEpoch);
        knownInstallationIds = List.copyOf(knownInstallationIds);
        if (revision < 0 || knownInstallationIds.size() > MAX_TRANSACTIONS
                || new HashSet<>(knownInstallationIds).size() != knownInstallationIds.size()
                || activeInstallationId != null && !knownInstallationIds.contains(activeInstallationId)) {
            throw new IllegalArgumentException("Invalid primary lobby deployment index");
        }
    }

    boolean hasCapacityForInstallation() {
        return knownInstallationIds.size() < MAX_TRANSACTIONS;
    }

    PrimaryLobbyTransactionIndex activate(UUID id) {
        if (activeInstallationId != null || knownInstallationIds.contains(id)) {
            throw new IllegalStateException("Primary lobby index already has an active installation");
        }
        var ids = new ArrayList<>(knownInstallationIds);
        ids.add(id);
        return new PrimaryLobbyTransactionIndex(saveOwnerId, indexId, migrationEpoch, Math.incrementExact(revision), id, ids);
    }

    PrimaryLobbyTransactionIndex clear() {
        return new PrimaryLobbyTransactionIndex(saveOwnerId, indexId, migrationEpoch, Math.incrementExact(revision),
            null, knownInstallationIds);
    }

    PrimaryLobbyTransactionIndex archive(UUID id) {
        var ids = new ArrayList<>(knownInstallationIds);
        if (id.equals(activeInstallationId) || !ids.remove(id)) throw new IllegalArgumentException("Invalid archive transaction");
        return new PrimaryLobbyTransactionIndex(saveOwnerId, indexId, migrationEpoch, Math.incrementExact(revision),
            activeInstallationId, ids);
    }
}
