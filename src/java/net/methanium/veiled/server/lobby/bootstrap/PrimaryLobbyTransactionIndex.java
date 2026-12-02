package net.methanium.veiled.server.lobby.bootstrap;

import java.util.AbstractList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

record PrimaryLobbyTransactionIndex(UUID saveOwnerId, UUID indexId, UUID migrationEpoch,
        long revision, UUID activeInstallationId, List<UUID> knownInstallationIds) {
    private static final int MAX_LEGACY_TRANSACTIONS = 500;
    private static final String RETAINED_LIMIT_PROPERTY = "veiled.primaryLobby.retainedTransactions";

    PrimaryLobbyTransactionIndex {
        Objects.requireNonNull(saveOwnerId);
        Objects.requireNonNull(indexId);
        Objects.requireNonNull(migrationEpoch);
        boolean legacy = !(knownInstallationIds instanceof PrimaryLobbyIndexPages.PagedIds || knownInstallationIds instanceof ChangedIds);
        if (legacy) knownInstallationIds = List.copyOf(knownInstallationIds);
        if (revision < 0 || legacy && (knownInstallationIds.size() > MAX_LEGACY_TRANSACTIONS
                || new HashSet<>(knownInstallationIds).size() != knownInstallationIds.size())
                || activeInstallationId != null && !knownInstallationIds.contains(activeInstallationId)) {
            throw new IllegalArgumentException("Invalid primary lobby deployment index");
        }
    }

    boolean hasCapacityForInstallation() throws java.io.IOException {
        String configured = System.getProperty(RETAINED_LIMIT_PROPERTY, "500");
        try {
            int limit = Integer.parseInt(configured);
            if (limit <= 0) throw new NumberFormatException();
            return knownInstallationIds.size() < limit;
        } catch (NumberFormatException invalid) {
            throw new java.io.IOException("Invalid " + RETAINED_LIMIT_PROPERTY + " setting. Expected a positive integer.", invalid);
        }
    }

    PrimaryLobbyTransactionIndex activate(UUID id) {
        if (activeInstallationId != null || knownInstallationIds.contains(id)) {
            throw new IllegalStateException("Primary lobby index already has an active installation");
        }
        return new PrimaryLobbyTransactionIndex(saveOwnerId, indexId, migrationEpoch, Math.incrementExact(revision),
            id, new ChangedIds(knownInstallationIds, id, -1));
    }

    PrimaryLobbyTransactionIndex clear() {
        return new PrimaryLobbyTransactionIndex(saveOwnerId, indexId, migrationEpoch, Math.incrementExact(revision),
            null, knownInstallationIds);
    }

    PrimaryLobbyTransactionIndex archive(UUID id) {
        int position = knownInstallationIds.indexOf(id);
        if (id.equals(activeInstallationId) || position < 0) throw new IllegalArgumentException("Invalid archive transaction");
        return new PrimaryLobbyTransactionIndex(saveOwnerId, indexId, migrationEpoch, Math.incrementExact(revision),
            activeInstallationId, new ChangedIds(knownInstallationIds, null, position));
    }

    private static final class ChangedIds extends AbstractList<UUID> {
        private final List<UUID> previous;
        private final UUID append;
        private final int removed;

        private ChangedIds(List<UUID> previous, UUID append, int removed) {
            this.previous = previous;
            this.append = append;
            this.removed = removed;
        }

        @Override public int size() { return append == null ? previous.size() - 1 : Math.incrementExact(previous.size()); }

        @Override public UUID get(int index) {
            Objects.checkIndex(index, size());
            if (append != null && index == previous.size()) return append;
            return previous.get(removed >= 0 && index >= removed ? index + 1 : index);
        }
    }
}
