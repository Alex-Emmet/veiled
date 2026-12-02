package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;

public record PrimaryLobbyOwnership(UUID ownerId, String purpose, Enrollment enrollment, Layout layout,
        UUID indexId, UUID migrationEpoch) {
    public enum Enrollment { UNENROLLED, ENROLLED, DECOMMISSIONED }
    public enum Layout { LEGACY, INDEXED }
    private static final String PURPOSE = "public-lobby";

    public PrimaryLobbyOwnership {
        Objects.requireNonNull(ownerId);
        Objects.requireNonNull(enrollment);
        Objects.requireNonNull(layout);
        if (!PURPOSE.equals(purpose) || enrollment == Enrollment.UNENROLLED
                || (indexId == null) != (migrationEpoch == null)
                || (layout == Layout.INDEXED) != (indexId != null)) {
            throw new IllegalArgumentException("Invalid primary save ownership");
        }
    }

    PrimaryLobbyOwnership(UUID ownerId, String purpose) {
        this(ownerId, purpose, Enrollment.ENROLLED, Layout.LEGACY, null, null);
    }

    PrimaryLobbyOwnership indexed(UUID index, UUID epoch) {
        return new PrimaryLobbyOwnership(ownerId, purpose, enrollment, Layout.INDEXED, index, epoch);
    }

    PrimaryLobbyOwnership decommissioned() {
        return new PrimaryLobbyOwnership(ownerId, purpose, Enrollment.DECOMMISSIONED, layout, indexId, migrationEpoch);
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Pass the path to one stopped Minecraft save");
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Path backup = enrollOffline(Path.of(args[0]));
        System.out.println("Original terrain will be retained at " + backup);
    }

    public static boolean isEnrolled(Path primaryDimension) throws IOException {
        return enrollment(primaryDimension) == Enrollment.ENROLLED;
    }

    public static Enrollment enrollment(Path primaryDimension) throws IOException {
        Path root = directory(primaryDimension);
        PrimaryLobbyFiles.checkDirectories(root);
        if (PrimaryLobbyFiles.exists(root.resolve("owner.json"))) {
            var owner = require(primaryDimension);
            if (owner.enrollment() == Enrollment.ENROLLED && PrimaryLobbyFiles.exists(PrimaryLobbyOfflineRestore.marker(root))) {
                throw new IOException("An offline original terrain restore must finish before this save can open");
            }
            return owner.enrollment();
        }
        if (PrimaryLobbyFiles.exists(root)) {
            throw new IOException("Primary lobby installation directory has no ownership marker: " + root);
        }
        return Enrollment.UNENROLLED;
    }

    public static PrimaryLobbyOwnership require(Path primaryDimension) throws IOException {
        Path marker = directory(primaryDimension).resolve("owner.json");
        try {
            return PrimaryLobbyJournalStore.read(marker, PrimaryLobbyOwnership.class);
        } catch (NoSuchFileException absent) {
            throw new PrimaryLobbyInstaller.IdentityException("Enroll the intended primary save offline before public lobby installation: " + primaryDimension, absent);
        }
    }

    public static Path enrollOffline(Path save) throws IOException {
        return enrollOffline(save, DimensionType.getStorageFolder(Level.OVERWORLD, save));
    }

    static Path enrollOffline(Path save, Path primary) throws IOException {
        save = save.toAbsolutePath().normalize();
        primary = primary.toAbsolutePath().normalize();
        if (!primary.startsWith(save)) throw new IOException("Primary dimension is outside the save: " + primary);
        PrimaryLobbyFiles.checkDirectories(save);
        if (!Files.isDirectory(save)) throw new IOException("Primary save directory does not exist: " + save);
        Path sessionLock = save.resolve(LevelResource.LOCK_FILE.id());
        if (PrimaryLobbyFiles.exists(sessionLock)) PrimaryLobbyFiles.checkFile(sessionLock);
        try (var channel = FileChannel.open(sessionLock, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                java.nio.file.LinkOption.NOFOLLOW_LINKS); var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Primary save is open: " + save);
            Path root = directory(primary);
            var enrollment = enrollment(primary);
            if (enrollment == Enrollment.DECOMMISSIONED) {
                throw new IOException("Primary lobby save was decommissioned: " + primary);
            }
            if (enrollment == Enrollment.UNENROLLED) {
                PrimaryLobbyFiles.mkdir(primary);
                Path staging = Files.createTempDirectory(primary, ".veiled-lobby-enrollment-");
                try {
                    PrimaryLobbyJournalStore.write(staging.resolve("owner.json"), PrimaryLobbyOwnership.class,
                        new PrimaryLobbyOwnership(UUID.randomUUID(), PURPOSE));
                    PrimaryLobbyFiles.move(staging, root);
                } finally {
                    net.methanium.veiled.infrastructure.world.storage.FileTreeOps.deleteTree(staging);
                }
            }
            return root.resolve("migration-original");
        } catch (OverlappingFileLockException failure) {
            throw new IOException("Primary save is open: " + save, failure);
        }
    }

    static Path directory(Path primaryDimension) {
        return primaryDimension.toAbsolutePath().normalize().resolve(".veiled-lobby");
    }
}
