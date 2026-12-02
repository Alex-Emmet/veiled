package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

final class MetadataWriteSlots {
    private static final String PROTOCOL = "primary-lobby-metadata-slots-1";
    private static final Set<String> ROOT_TARGETS = Set.of("owner.json", "installed.json", "last-ready.json",
        "last-stable.json", "deployment-index.json", "metadata-migration.json", "offline-restore.json");
    private static final Set<String> TRANSACTION_TARGETS = Set.of("transaction.json", "cleanup.json", "staging-plan.json",
        LobbyQuarantineInventory.FILE);
    private static final Set<String> BUNDLE_TARGETS = Set.of("intent.json", "copy-plan.json", LobbyCopyProgress.FILE);

    private MetadataWriteSlots() {}

    static void enable(Path root) throws IOException {
        Path marker = marker(root);
        if (Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) {
            reviewPreexistingSlots(root);
            Files.createFile(marker);
            DurableFiles.forceFile(marker);
            DurableFiles.forceDirectory(root);
        }
        requireProtocol(root);
    }

    private static void reviewPreexistingSlots(Path root) throws IOException {
        try (var paths = Files.find(root, 4, (path, attributes) -> {
            String name = path.getFileName().toString();
            if (!name.startsWith(".") || !name.endsWith(".next")) return false;

            Path target = path.resolveSibling(name.substring(1, name.length() - ".next".length()));
            return root.equals(ownedRoot(target));
        })) {
            var slot = paths.findFirst();
            if (slot.isPresent()) throw new IOException("Unclassified primary lobby metadata slot: " + slot.orElseThrow());
        } catch (java.io.UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    static Path slot(Path target) throws IOException {
        Path root = ownedRoot(target);
        if (root == null || Files.notExists(marker(root), LinkOption.NOFOLLOW_LINKS)) return null;

        requireProtocol(root);
        return target.resolveSibling("." + target.getFileName() + ".next");
    }

    static void reconcile(Path target) throws IOException {
        Path slot = slot(target);
        if (slot == null || Files.notExists(slot, LinkOption.NOFOLLOW_LINKS)) return;

        PrimaryLobbyFiles.checkFile(slot);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && Files.mismatch(target, slot) == -1) {
            DurableFiles.forceFile(target);
            DurableFiles.forceDirectory(target.getParent());
            Files.delete(slot);
            DurableFiles.forceDirectory(target.getParent());
            return;
        }

        Path root = ownedRoot(target);
        Path recovery = root.resolve("metadata-recovery").resolve(root.relativize(target)).resolve(UUID.randomUUID() + ".json");
        PrimaryLobbyFiles.mkdir(recovery.getParent());
        DurableFiles.forceFile(slot);
        Files.move(slot, recovery, StandardCopyOption.ATOMIC_MOVE);
        DurableFiles.forceDirectory(recovery.getParent());
        DurableFiles.forceDirectory(slot.getParent());
    }

    static boolean present(Path target) throws IOException {
        Path slot = slot(target);
        return slot != null && !Files.notExists(slot, LinkOption.NOFOLLOW_LINKS);
    }

    private static Path ownedRoot(Path target) {
        Path parent = target.getParent();
        if (parent == null) return null;

        String name = target.getFileName().toString();
        if (parent.getFileName().toString().equals(".veiled-lobby")) {
            return ROOT_TARGETS.contains(name) ? parent : null;
        }
        if ((parent.getFileName().toString().equals("staging-plan-pages")
                || parent.getFileName().toString().equals("copy-plan-pages")) && LobbyCopyPlanStore.isPageName(name)) {
            String directory = parent.getFileName().toString();
            String descriptor = directory.replace("-pages", ".json");
            return ownedRoot(parent.resolveSibling(descriptor));
        }

        Path group = parent.getParent();
        if (group != null && group.getFileName() != null && group.getFileName().toString().equals(".veiled-lobby")
                && parent.getFileName().toString().equals("history") && uuidFile(name)) return group;
        if (group == null || group.getParent() == null || group.getParent().getFileName() == null
                || !group.getParent().getFileName().toString().equals(".veiled-lobby")) return null;

        String kind = parent.getFileName().toString();
        if (!uuid(kind)) return null;

        return switch (group.getFileName().toString()) {
            case "transactions" -> TRANSACTION_TARGETS.contains(name) ? group.getParent() : null;
            case "bundle-operations" -> BUNDLE_TARGETS.contains(name) ? group.getParent() : null;
            case "bundle-collection" -> name.equals("intent.json") || name.equals(LobbyQuarantineInventory.FILE) ? group.getParent() : null;
            case "offline-recovery", "offline-metadata-recovery" -> name.equals("intent.json") ? group.getParent() : null;
            default -> null;
        };
    }

    private static Path marker(Path root) {
        return root.resolve(PROTOCOL);
    }

    private static void requireProtocol(Path root) throws IOException {
        PrimaryLobbyFiles.checkFile(root.resolve("owner.json"));
        PrimaryLobbyFiles.checkFile(marker(root));
        if (Files.size(marker(root)) != 0) throw new IOException("Invalid primary lobby metadata write policy: " + marker(root));
    }

    private static boolean uuidFile(String value) {
        return value.endsWith(".json") && uuid(value.substring(0, value.length() - 5));
    }

    private static boolean uuid(String value) {
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
