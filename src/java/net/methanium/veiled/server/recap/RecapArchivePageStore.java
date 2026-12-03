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
import java.sql.SQLException;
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
import net.methanium.veiled.network.recap.RecapArchiveRecords;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.network.recap.RecapCodec;
import net.methanium.veiled.network.recap.RecapProtocol;
import net.methanium.veiled.presentation.recap.FinalMatchProjection;
import net.methanium.veiled.presentation.recap.MatchRecapProjector;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.RecapBounds;
import net.methanium.veiled.presentation.recap.model.RecapMessage;
import net.methanium.veiled.presentation.recap.model.VictoryStory;
import net.methanium.veiled.presentation.recap.model.PersonalResult;
import net.methanium.veiled.presentation.recap.model.RecapKey;

final class RecapArchivePageStore {
    private static final String OBSERVER = "observer";
    private static final String AUDIENCE = "audience.bin";
    private static final String LEGACY = "legacy.bin";
    private static final String STAGING_PREFIX = ".staging-";
    private static final String RETIRED_PREFIX = ".retired-";
    private static final int AUDIENCE_ENTRY_BYTES = 17;

    record Page(long ordinal, Long previous, long end, RecapArchiveSectionFile.Page chunk) {}

    record Published(Path directory, RecapArchiveManifest manifest, Map<UUID, PersonalResult> audience, long bytes,
            Published observer) {
        Published projection(UUID viewer) {
            var result = audience.get(viewer);
            if (result == null) return null;
            return result == PersonalResult.OBSERVER ? observer : this;
        }

        Published at(Path directory) {
            return new Published(directory, manifest, audience, bytes,
                observer == null ? null : observer.at(directory.resolve(OBSERVER)));
        }
    }

    private final Path root;
    private final Set<String> sections;

    RecapArchivePageStore(Path root, Set<String> sections) {
        this.root = root;
        this.sections = Set.copyOf(sections);
    }

    List<Published> recover() throws IOException {
        DurableFiles.createDirectories(root);
        var recovered = new HashMap<RecapKey, Published>();
        try (var archives = Files.newDirectoryStream(root)) {
            for (Path path : archives) {
                if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
                String name = path.getFileName().toString();
                if (name.startsWith(RETIRED_PREFIX)) {
                    FileTreeOps.deleteTree(path);
                    continue;
                }
                boolean staged = name.startsWith(STAGING_PREFIX);
                String identity = staged ? name.substring(STAGING_PREFIX.length()) : name;
                if (!identity.matches("[0-9a-f-]{73}")) continue;
                if (staged && Files.notExists(path.resolve(RecapArchiveFacts.FILE), LinkOption.NOFOLLOW_LINKS)) {
                    Veiled.LOGGER.debug("Skipping staged recap archive {} without sealed facts", name);
                    continue;
                }

                try {
                    var archive = staged ? resume(path) : readPublished(path, false);
                    if (!identity.equals(directoryName(archive.manifest().key()))) {
                        throw new IOException("Recap archive directory identity mismatch");
                    }
                    recovered.put(archive.manifest().key(), archive);
                } catch (RecapArchiveManifest.LegacyFormatException legacy) {
                    Veiled.LOGGER.info("Skipping recap archive {}: {}", name, legacy.getMessage());
                } catch (IOException | RuntimeException failure) {
                    Veiled.LOGGER.warn("Could not recover recap archive {}", name, failure);
                }
            }
        }
        return recovered.values().stream().sorted(Comparator.comparingLong(value -> value.manifest().sequence())).toList();
    }

    private Published readPublished(Path directory, boolean publicProjection) throws IOException {
        var manifest = RecapArchiveManifest.read(directory, sections);
        manifest.projection().verify(directory.resolve(RecapProjectionIndex.FILE));
        if (manifest.facts() != null) manifest.facts().verify(directory.resolve(RecapArchiveFacts.FILE));
        var audience = readAudience(directory, manifest.audience());
        if (manifest.legacy() != null) manifest.legacy().verify(directory.resolve(LEGACY));
        for (var section : manifest.sections().entrySet()) {
            RecapArchiveSectionFile.verifyIndex(directory, section.getKey(), section.getValue());
        }
        Published observer = null;
        long bytes = manifest.totalBytes(directory);
        if (manifest.observer() != null) {
            if (publicProjection) throw new IOException("Nested observer projection");
            Path publicDirectory = directory.resolve(OBSERVER);
            manifest.observer().verify(publicDirectory.resolve(RecapArchiveManifest.FILE));
            try {
                observer = readPublished(publicDirectory, true);
            } catch (RecapArchiveManifest.LegacyFormatException legacy) {
                throw new IOException("Invalid observer projection manifest", legacy);
            }
            var publicManifest = observer.manifest();
            if (!publicManifest.key().equals(manifest.key()) || publicManifest.revision() != manifest.revision()
                    || publicManifest.sequence() != manifest.sequence() || publicManifest.generation() != manifest.generation()
                    || publicManifest.terminalFact() != 0 || publicManifest.outcomeFact() != 0
                    || publicManifest.facts() != null || publicManifest.observer() != null
                    || !observer.audience().equals(observerAudience(audience))) {
                throw new IOException("Observer projection does not match the recap archive");
            }
            bytes = Math.addExact(bytes, observer.bytes());
        } else if (!publicProjection) {
            audience = participants(audience);
        }
        return new Published(directory, manifest, audience, bytes, observer);
    }

    Published publish(RecapKey key, long sequence, FinalMatchProjection source, Map<UUID, PersonalResult> audience)
            throws IOException {
        var installed = installed(key, sequence, source.identity().generation());
        if (installed != null) return installed;

        DurableFiles.createDirectories(root);
        Path staging = root.resolve(STAGING_PREFIX + directoryName(key));
        if (!Files.exists(staging, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(staging);
        try {
            if (!Files.isRegularFile(staging.resolve(RecapArchiveFacts.FILE), LinkOption.NOFOLLOW_LINKS)) {
                var receipt = writeAudience(staging, audience);
                DurableFiles.forceDirectory(staging);
                DurableFiles.forceDirectory(root);
                RecapArchiveFacts.write(staging, sequence, source, receipt);
            }
        } catch (SQLException failure) {
            throw new IOException("Could not capture recap facts", failure);
        }
        return resume(staging);
    }

    private Published resume(Path staging) throws IOException {
        RecapKey key;
        try (var facts = RecapArchiveFacts.open(staging)) {
            var boundary = facts.boundary();
            var identity = boundary.identity();
            key = new RecapKey(identity.room(), identity.match());
            if (!staging.getFileName().toString().equals(STAGING_PREFIX + directoryName(key))) {
                throw new IOException("Staged recap facts belong to another archive");
            }
            var audience = readAudience(staging, boundary.audience());
            var projector = new MatchRecapProjector();
            var index = facts.index();
            MatchRecapProjector.Timeline timeline = rows -> projector.forEachRow(index, rows);
            var summary = projector.story(boundary.result(), index)
                .withPublicHistory(FinalMatchProjection.publicHistory(facts.publicHistory()));
            var observer = publishObserver(staging, key, boundary.sequence(), identity.generation(), summary, audience);
            writeProjection(staging, key, boundary.sequence(), identity.generation(), identity.outcomeFact(), summary,
                boundary.audience(), RecapArchiveManifest.FileReceipt.create(staging.resolve(RecapArchiveFacts.FILE)),
                observer, records(summary, timeline), timeline);
        } catch (SQLException failure) {
            throw new IOException("Could not restore the sealed recap facts", failure);
        }
        return install(staging, key);
    }

    Published publish(RecapKey key, long sequence, MatchRecap recap, Map<UUID, PersonalResult> audience)
            throws IOException {
        var installed = installed(key, sequence, 0);
        if (installed != null) return installed;

        DurableFiles.createDirectories(root);
        Path staging = Files.createTempDirectory(root, STAGING_PREFIX);
        MatchRecapProjector.Timeline timeline = sink -> {
            for (var row : recap.rows()) sink.accept(row);
        };

        try {
            var receipt = writeAudience(staging, audience);
            var observer = publishObserver(staging, key, sequence, 0, recap, audience);
            writeProjection(staging, key, sequence, 0, 0, recap, receipt, null, observer,
                records(recap, timeline), timeline);
            return install(staging, key);
        } finally {
            FileTreeOps.deleteTree(staging);
        }
    }

    private RecapArchiveManifest.FileReceipt publishObserver(Path directory, RecapKey key, long sequence,
            long generation, MatchRecap source, Map<UUID, PersonalResult> audience) throws IOException {
        var observers = observerAudience(audience);
        if (observers.isEmpty()) return null;

        Path target = directory.resolve(OBSERVER);
        DurableFiles.createDirectories(target);
        String result = source.aborted() ? "aborted" : source.winningTeam().name().toLowerCase(java.util.Locale.ROOT);
        var story = new VictoryStory(RecapMessage.of("result.veiled.winning." + result), List.of(), List.of());
        var summary = new MatchRecap(source.matchId(), source.revision(), new RecapBounds(0, 0),
            source.winningTeam(), source.aborted(), List.of(), story, List.of(), List.of(), Map.of(), source.publicHistory());
        writeProjection(target, key, sequence, generation, 0, summary, writeAudience(target, observers), null, null,
            records(summary, sink -> {}), sink -> {});
        return RecapArchiveManifest.FileReceipt.create(target.resolve(RecapArchiveManifest.FILE));
    }

    private static Map<UUID, PersonalResult> observerAudience(Map<UUID, PersonalResult> audience) {
        var results = new HashMap<UUID, PersonalResult>();
        audience.forEach((id, result) -> {
            if (result == PersonalResult.OBSERVER) results.put(id, result);
        });
        return Map.copyOf(results);
    }

    private static Map<UUID, PersonalResult> participants(Map<UUID, PersonalResult> audience) {
        var results = new HashMap<>(audience);
        results.values().removeIf(result -> result == PersonalResult.OBSERVER);
        return Map.copyOf(results);
    }

    private static Map<String, RecapArchiveSectionFile.Records> records(MatchRecap recap, MatchRecapProjector.Timeline timeline) {
        var result = new HashMap<String, RecapArchiveSectionFile.Records>();
        for (var section : RecapArchiveSection.values()) {
            result.put(sectionId(section), sink -> {
                switch (section) {
                    case TIMELINE, TIMELINE_DETAILS, TIMELINE_EVIDENCE, BALLOT_VOTERS, BALLOT_REASONS ->
                        timeline.write(row -> RecapArchiveRecords.writeTimeline(row, section, sink));
                    default -> RecapArchiveRecords.write(recap, section, sink);
                }
            });
        }
        return result;
    }

    private void writeProjection(Path directory, RecapKey key, long sequence, long generation, long outcomeFact,
            MatchRecap recap, RecapArchiveManifest.FileReceipt audience, RecapArchiveManifest.FileReceipt facts,
            RecapArchiveManifest.FileReceipt observer, Map<String, RecapArchiveSectionFile.Records> records,
            MatchRecapProjector.Timeline timeline) throws IOException {
        if (!records.keySet().equals(sections)) throw new IllegalArgumentException("Wrong recap archive section directory");
        var descriptors = new TreeMap<String, RecapArchiveSectionFile.Descriptor>();
        try (var connection = RecapProjectionIndex.create(directory);
                var insert = RecapProjectionIndex.insert(connection);
                var evidence = RecapProjectionIndex.insertEvidence(connection)) {
            for (var section : new TreeMap<>(records).entrySet()) {
                String id = section.getKey();
                var descriptor = RecapProjectionIndex.completed(connection, directory, id);
                if (descriptor == null) {
                    descriptor = RecapArchiveSectionFile.write(directory, id, section.getValue(),
                        (identity, supporting, row, first, end) -> {
                            RecapProjectionIndex.add(insert, id, identity, row, first, end);
                            for (long fact : supporting) RecapProjectionIndex.addEvidence(evidence, fact, first);
                        });
                    RecapProjectionIndex.checkpoint(connection, directory, id, descriptor);
                }
                descriptors.put(id, descriptor);
            }
            RecapProjectionIndex.finish(connection, directory);
        } catch (SQLException failure) {
            throw new IOException("Could not publish recap projection index", failure);
        }
        var projection = RecapArchiveManifest.FileReceipt.create(directory.resolve(RecapProjectionIndex.FILE));
        long rows = descriptors.get(sectionId(RecapArchiveSection.TIMELINE)).rows();
        var legacy = writeLegacy(directory, recap, rows, timeline);
        var manifest = new RecapArchiveManifest(key, recap.revision(), sequence, generation, recap.bounds().historyThroughFactId(),
            outcomeFact, recap.bounds().outcomeEvaluatedAfterFactId(), System.currentTimeMillis(), recap.winningTeam(),
            recap.aborted(), audience, legacy, projection, facts, observer, descriptors);
        manifest.write(directory);
        DurableFiles.forceDirectory(directory);
    }

    private Published installed(RecapKey key, long sequence, long generation) throws IOException {
        Path target = root.resolve(directoryName(key));
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return null;
        var archive = readPublished(target, false);
        if (!archive.manifest().key().equals(key) || archive.manifest().sequence() != sequence
                || archive.manifest().generation() != generation) {
            throw new IOException("Recap archive identity already published");
        }
        DurableFiles.forceDirectory(root);
        return archive;
    }

    private Published install(Path staging, RecapKey key) throws IOException {
        Path target = root.resolve(directoryName(key));
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Recap archive identity already published");
        var archive = readPublished(staging, false);
        Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
        DurableFiles.forceDirectory(root);
        return archive.at(target);
    }

    private static String sectionId(RecapArchiveSection section) {
        return Integer.toString(section.tag());
    }

    Page page(Published archive, String section, String identity, long ordinal) throws IOException {
        var descriptor = archive.manifest().sections().get(section);
        if (descriptor == null) throw new IllegalArgumentException("Unknown recap archive section");
        boolean seek = section.equals(Integer.toString(RecapArchiveSection.TIMELINE.tag()));
        try (var connection = RecapProjectionIndex.open(archive.directory())) {
            var range = new RecapProjectionIndex.Range(0, descriptor.pages());
            if (seek && identity.startsWith("facts:")) {
                range = RecapProjectionIndex.seekEvidence(connection, identity.substring("facts:".length()), descriptor.pages());
            } else if (!identity.isEmpty()) {
                range = RecapProjectionIndex.lookup(connection, section, identity);
            }
            if (range == null || range.firstPage() == range.endPage()) return null;
            long position = ordinal < 0 ? range.firstPage() : ordinal;
            if (position < range.firstPage() || position >= range.endPage()) {
                throw new IOException("Recap cursor outside its query");
            }

            var chunk = RecapArchiveSectionFile.read(archive.directory(), section, descriptor, position);
            if (!seek && !identity.isEmpty() && !RecapProjectionIndex.matches(connection, section, identity, chunk.row())) {
                throw new IOException("Recap row outside its identity query");
            }
            Long previous = (identity.isEmpty() || seek) && chunk.part() == 0
                ? RecapProjectionIndex.previous(connection, section, chunk.row()) : null;
            return new Page(position, previous, seek ? descriptor.pages() : range.endPage(), chunk);
        } catch (SQLException failure) {
            throw new IOException("Could not query recap projection index", failure);
        }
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

    private static RecapArchiveManifest.FileReceipt writeLegacy(Path directory, MatchRecap recap, long rows,
            MatchRecapProjector.Timeline timeline) throws IOException {
        if (rows > RecapProtocol.LIMITS.maxRows()) return null;
        byte[] bytes;
        try {
            bytes = RecapCodec.encode(recap, Math.toIntExact(rows), timeline);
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
