package net.methanium.veiled.server.recap;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.network.recap.RecapCodec;
import net.methanium.veiled.network.recap.RecapProtocol;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.PersonalResult;
import net.methanium.veiled.presentation.recap.model.RecapKey;

final class RecapArchivePageStore {
    private static final String AUDIENCE = "audience.bin";
    private static final String LEGACY = "legacy.bin";
    private static final String STAGING_PREFIX = ".staging-";
    private static final String RETIRED_PREFIX = ".retired-";
    private static final int AUDIENCE_ENTRY_BYTES = 17;

    record Published(Path directory, RecapArchiveManifest manifest, Map<UUID, PersonalResult> audience, long bytes) {}

    private final Path root;
    private final Set<String> sections;

    RecapArchivePageStore(Path root, Set<String> sections) {
        this.root = root;
        this.sections = Set.copyOf(sections);
    }

    List<Published> recover() throws IOException {
        DurableFiles.createDirectories(root);
        var recovered = new ArrayList<Published>();
        try (var archives = Files.newDirectoryStream(root)) {
            for (Path path : archives) {
                if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
                String name = path.getFileName().toString();
                if (name.startsWith(STAGING_PREFIX) || name.startsWith(RETIRED_PREFIX)) {
                    FileTreeOps.deleteTree(path);
                    continue;
                }
                if (!name.matches("[0-9a-f-]{73}")) continue;
                try {
                    var manifest = RecapArchiveManifest.read(path, sections);
                    if (!name.equals(directoryName(manifest.key()))) throw new IOException("Recap archive directory identity mismatch");
                    var audience = readAudience(path, manifest.audience());
                    if (manifest.legacy() != null) manifest.legacy().verify(path.resolve(LEGACY));
                    for (var section : manifest.sections().entrySet()) {
                        RecapArchiveSectionFile.verifyIndex(path, section.getKey(), section.getValue());
                    }
                    recovered.add(new Published(path, manifest, audience, manifest.totalBytes(path)));
                } catch (IOException | IllegalArgumentException | ArithmeticException failure) {
                    Veiled.LOGGER.warn("Skipping unreadable recap archive {}", name, failure);
                }
            }
        }
        recovered.sort(Comparator.comparingLong(value -> value.manifest().sequence()));
        return recovered;
    }

    Published publish(RecapKey key, long sequence, long generation, long terminalFact, long outcomeFact,
            MatchRecap recap, Map<UUID, PersonalResult> audience, Map<String, RecapArchiveSectionFile.Records> records) throws IOException {
        if (!records.keySet().equals(sections)) throw new IllegalArgumentException("Wrong recap archive section directory");
        DurableFiles.createDirectories(root);
        Path target = root.resolve(directoryName(key));
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Recap archive identity already published");
        Path staging = Files.createTempDirectory(root, STAGING_PREFIX);
        try {
            var audienceReceipt = writeAudience(staging, audience);
            var descriptors = new TreeMap<String, RecapArchiveSectionFile.Descriptor>();
            for (var section : records.entrySet()) {
                descriptors.put(section.getKey(), RecapArchiveSectionFile.write(staging, section.getKey(), section.getValue()));
            }
            var legacy = writeLegacy(staging, recap);
            var manifest = new RecapArchiveManifest(key, recap.revision(), sequence, generation, terminalFact, outcomeFact,
                System.currentTimeMillis(), recap.winningTeam(), recap.aborted(), audienceReceipt, legacy, descriptors);
            manifest.write(staging);
            long bytes = manifest.totalBytes(staging);
            DurableFiles.forceDirectory(staging);
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            DurableFiles.forceDirectory(root);
            return new Published(target, manifest, audience, bytes);
        } finally {
            FileTreeOps.deleteTree(staging);
        }
    }

    RecapArchiveSectionFile.Page page(Published archive, String section, long ordinal) throws IOException {
        var descriptor = archive.manifest().sections().get(section);
        if (descriptor == null) throw new IllegalArgumentException("Unknown recap archive section");
        return RecapArchiveSectionFile.read(archive.directory(), section, descriptor, ordinal);
    }

    byte[] legacyFragment(Published archive, int index) throws IOException {
        var legacy = archive.manifest().legacy();
        int fragment = RecapProtocol.LIMITS.maxFragmentBytes();
        long offset = Math.multiplyExact((long) index, fragment);
        if (legacy == null || offset < 0 || offset >= legacy.bytes()) throw new IllegalArgumentException("Invalid recap fragment index");

        var bytes = ByteBuffer.allocate((int) Math.min(fragment, legacy.bytes() - offset));
        try (var file = FileChannel.open(archive.directory().resolve(LEGACY))) {
            RecapArchiveSectionFile.readFully(file, bytes, offset);
        }
        return bytes.array();
    }

    void retire(Published archive) throws IOException {
        Path retired = root.resolve(RETIRED_PREFIX + archive.directory().getFileName());
        Files.move(archive.directory(), retired, StandardCopyOption.ATOMIC_MOVE);
        DurableFiles.forceDirectory(root);
        FileTreeOps.deleteTree(retired);
        DurableFiles.forceDirectory(root);
    }

    boolean contains(RecapKey key) {
        return Files.isDirectory(root.resolve(directoryName(key)), LinkOption.NOFOLLOW_LINKS);
    }

    private static RecapArchiveManifest.FileReceipt writeAudience(Path directory,
            Map<UUID, PersonalResult> audience) throws IOException {
        Path file = directory.resolve(AUDIENCE);
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
            for (var entry : new TreeMap<>(audience).entrySet()) {
                RecapArchiveManifest.uuid(out, entry.getKey());
                out.writeByte(entry.getValue().ordinal());
            }
        }
        DurableFiles.forceFile(file);
        return RecapArchiveManifest.FileReceipt.create(file);
    }

    private static Map<UUID, PersonalResult> readAudience(Path directory,
            RecapArchiveManifest.FileReceipt receipt) throws IOException {
        if (receipt.bytes() % AUDIENCE_ENTRY_BYTES != 0) throw new IOException("Invalid recap audience size");
        Path file = directory.resolve(AUDIENCE);
        receipt.verify(file);
        var audience = new HashMap<UUID, PersonalResult>();
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            var values = PersonalResult.values();
            for (long remaining = receipt.bytes(); remaining > 0; remaining -= AUDIENCE_ENTRY_BYTES) {
                UUID id = RecapArchiveManifest.uuid(in);
                int result = in.readUnsignedByte();
                if (result >= values.length || audience.put(id, values[result]) != null) {
                    throw new IOException("Invalid recap audience record");
                }
            }
            if (in.read() != -1) throw new IOException("Trailing recap audience bytes");
        }
        return Map.copyOf(audience);
    }

    private static RecapArchiveManifest.FileReceipt writeLegacy(Path directory, MatchRecap recap) throws IOException {
        byte[] bytes;
        try {
            bytes = RecapCodec.encode(recap);
        } catch (IllegalArgumentException unsupported) {
            return null;
        }
        Path file = directory.resolve(LEGACY);
        Files.write(file, bytes);
        DurableFiles.forceFile(file);
        return RecapArchiveManifest.FileReceipt.create(file);
    }

    private static String directoryName(RecapKey key) {
        return key.roomEpoch() + "-" + key.matchId();
    }
}
