package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.Phase;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyTransactionRecord.CleanupState;

final class PrimaryLobbyAbandoned {
    private static final Set<String> PAYLOADS = Set.of("backup", "discarded", "staging", "move-probe");

    record Payload(String name, String digest, boolean directory) {
        Payload {
            if (!(PAYLOADS.contains(name) || !directory && isLegacySlot(name)) || !PrimaryLobbyFiles.isDigest(digest)) {
                throw new IllegalArgumentException("Invalid abandoned lobby payload");
            }
        }
    }

    record Plan(UUID owner, UUID index, long revision, UUID installation, List<Payload> payloads) {
        Plan {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(index);
            Objects.requireNonNull(installation);
            payloads = List.copyOf(payloads);
            if (revision < 0 || payloads.stream().map(Payload::name).distinct().count() != payloads.size()) {
                throw new IllegalArgumentException("Invalid abandoned lobby review plan");
            }
        }

        String digest() {
            return PrimaryLobbyFiles.digest(StrictJson.GSON.toJson(this).getBytes(StandardCharsets.UTF_8));
        }
    }

    record Intent(UUID operation, Plan plan, boolean quarantined, boolean complete) {
        Intent {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(plan);
            if (complete && !quarantined) throw new IllegalArgumentException("Unquarantined abandonment");
        }
    }

    private final Path operations;
    private final PrimaryLobbyJournalStore store;

    PrimaryLobbyAbandoned(Path root, PrimaryLobbyJournalStore store) {
        this.operations = root.resolve("offline-recovery");
        this.store = store;
    }

    List<Plan> inspect(PrimaryLobbyOwnership owner, IoCancellation cancellation) throws IOException {
        var index = store.index(owner);
        var protectedIds = protectedIds(owner, index);
        var plans = new ArrayList<Plan>();
        for (var id : index.knownInstallationIds()) {
            cancellation.check();
            if (protectedIds.contains(id)) continue;

            var record = store.transaction(owner, id);
            if (!record.progress().terminal() || record.cleanupState() == CleanupState.CLEANUP_INTENT) continue;

            try {
                var payloads = inspectPayloads(store.transactionPath(id).getParent(), true, cancellation);
                plans.add(new Plan(owner.ownerId(), index.indexId(), index.revision(), id, payloads));
            } catch (PrimaryLobbyInstaller.IdentityException unclassified) {
                System.out.println(unclassified.getMessage());
            }
        }
        return List.copyOf(plans);
    }

    void quarantine(PrimaryLobbyOwnership owner, Plan reviewed, IoCancellation cancellation) throws IOException {
        if (!inspect(owner, cancellation).contains(reviewed)) throw invalid("Stopped-save reclamation plan is stale");

        var intent = new Intent(UUID.randomUUID(), reviewed, false, false);
        Path operation = LobbyDeploymentOperations.begin(operations, intent.operation(), Intent.class, intent);
        resume(owner, operation, intent, cancellation);
    }

    void recover(PrimaryLobbyOwnership owner, IoCancellation cancellation) throws IOException {
        LobbyDeploymentOperations.recover(operations, Intent.class, cancellation, (operation, intent) -> {
            LobbyDeploymentOperations.requireOwner(operation, owner.ownerId(), intent.plan().owner(), intent.operation());
            if (!intent.complete()) resume(owner, operation, intent, cancellation);
        });
    }

    private void resume(PrimaryLobbyOwnership owner, Path operation, Intent intent, IoCancellation cancellation) throws IOException {
        var plan = intent.plan();
        var index = store.index(owner);
        var id = plan.installation();
        if (!plan.owner().equals(owner.ownerId()) || !plan.index().equals(index.indexId())
                || protectedIds(owner, index).contains(id)) {
            throw invalid("Offline recovery targets a protected installation " + operation);
        }

        Path transaction = store.transactionPath(id).getParent();
        Path archive = operation.resolve("payload");
        var record = store.transaction(owner, id);
        if (!record.progress().terminal() || record.cleanupState() == CleanupState.CLEANUP_INTENT) {
            throw invalid("Offline recovery targets an unsettled installation " + operation);
        }
        boolean indexed = index.knownInstallationIds().contains(id);
        if (indexed ? index.revision() != plan.revision() : !intent.quarantined() || index.revision() != plan.revision() + 1) {
            throw invalid("Offline recovery no longer matches the reviewed deployment index " + operation);
        }

        PrimaryLobbyFiles.mkdir(archive);
        var original = inspectPayloads(transaction, true, cancellation);
        var archived = inspectPayloads(archive, false, cancellation);
        if (!plan.payloads().containsAll(original) || !plan.payloads().containsAll(archived)) {
            throw invalid("Offline recovery payload changed after review " + operation);
        }
        for (var expected : plan.payloads()) {
            boolean sourcePresent = original.contains(expected);
            boolean targetPresent = archived.contains(expected);
            if (sourcePresent == targetPresent || intent.quarantined() && sourcePresent) {
                throw invalid("Conflicting offline recovery paths for " + expected.name() + " in " + operation);
            }
            if (sourcePresent) movePayload(transaction.resolve(expected.name()), archive.resolve(expected.name()), expected.directory());
        }
        if (!inspectPayloads(archive, false, cancellation).equals(plan.payloads())) {
            throw invalid("Offline recovery archive differs from the reviewed plan " + operation);
        }
        DurableFiles.forceDirectory(archive);
        DurableFiles.forceDirectory(transaction);
        LobbyDeploymentOperations.write(operation, Intent.class, new Intent(intent.operation(), plan, true, false));
        if (indexed) {
            if (record.cleanupState() != CleanupState.CLEANUP_COMPLETE) {
                var cleaned = record.update(record.progress(), CleanupState.CLEANUP_COMPLETE);
                store.replace(record, cleaned);
                record = cleaned;
            }
            store.archive(owner, record);
        } else {
            store.verifyArchived(record);
        }
        LobbyDeploymentOperations.write(operation, Intent.class, new Intent(intent.operation(), plan, true, true));
    }

    private Set<UUID> protectedIds(PrimaryLobbyOwnership owner, PrimaryLobbyTransactionIndex index) throws IOException {
        var protectedIds = new HashSet<UUID>();
        var stable = store.lastStable();
        for (var receipt : new PrimaryLobbyReceipt[] {store.installed(), store.lastReady(), stable == null ? null : stable.installation()}) {
            if (receipt == null) continue;

            if (!owner.ownerId().equals(receipt.saveOwnerId())) throw invalid("Foreign primary lobby receipt");
            protectedIds.add(receipt.installationId());
        }
        var active = index.activeInstallationId();
        if (active != null) {
            protectedIds.add(active);
            var previous = store.transaction(owner, active).progress().previous();
            if (previous != null) protectedIds.add(previous.installationId());
        }
        return protectedIds;
    }

    private static List<Payload> inspectPayloads(Path directory, boolean transaction, IoCancellation cancellation) throws IOException {
        var result = new ArrayList<Payload>();
        try (var paths = Files.list(directory)) {
            for (Path child : paths.sorted().toList()) {
                cancellation.check();
                String name = child.getFileName().toString();
                if (transaction && List.of("transaction.json", "cleanup.json", "staging-plan.json", "staging-plan-pages").contains(name)) continue;

                if (PAYLOADS.contains(name)) {
                    result.add(new Payload(name, PrimaryLobbyFiles.treeDigest(child, cancellation), true));
                } else if (isLegacySlot(name)) {
                    PrimaryLobbyFiles.checkFile(child);
                    result.add(new Payload(name, LobbyCopyPlan.digest(child, cancellation), false));
                } else {
                    throw invalid("Unclassified primary lobby payload " + child);
                }
            }
        }
        return result;
    }

    static boolean isLegacySlot(String name) {
        return name.matches("\\.lobby-[A-Za-z0-9]+\\.tmp");
    }

    private static void movePayload(Path source, Path target, boolean directory) throws IOException {
        if (directory) {
            PrimaryLobbyFiles.move(source, target);
        } else {
            PrimaryLobbyFiles.checkFile(source);
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
            DurableFiles.forceDirectory(target.getParent());
            DurableFiles.forceDirectory(source.getParent());
        }
    }

    private static IOException invalid(String message) {
        return new PrimaryLobbyInstaller.IdentityException(message);
    }
}
