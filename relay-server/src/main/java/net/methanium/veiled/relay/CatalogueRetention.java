package net.methanium.veiled.relay;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;

final class CatalogueRetention {
    private static final Pattern DATABASE_NAME = Pattern.compile("([a-f0-9]{64})\\.mv\\.db");

    record Candidate(String identity, long bytes) {
        Candidate {
            PackagePaths.requireHash(identity);
            if (bytes < 0) throw new IllegalArgumentException("Negative catalogue generation size");
        }
    }
    record Ignored(String entry, String reason) { }
    record Failure(String identity, String reason) { }

    record Plan(String active, List<String> retained, List<Candidate> candidates, List<Ignored> ignored) {
        Plan {
            PackagePaths.requireHash(active);
            retained = List.copyOf(retained);
            candidates = List.copyOf(candidates);
            ignored = List.copyOf(ignored);
            if (!retained.contains(active)) throw new IllegalArgumentException("Active catalogue generation must be retained");
            var identities = new HashSet<String>();
            for (String identity : retained) identities.add(PackagePaths.requireHash(identity));
            for (var candidate : candidates) {
                if (!identities.add(candidate.identity())) throw new IllegalArgumentException("Conflicting catalogue retention plan");
            }
        }
    }

    record Report(Plan plan, boolean apply, boolean online, List<String> removed, List<String> leased, Failure failure) {
        Report {
            removed = List.copyOf(removed);
            leased = List.copyOf(leased);
        }
    }

    @FunctionalInterface
    interface Deletion { void delete(Path path) throws IOException; }

    private CatalogueRetention() { }

    static Plan plan(CatalogueStore store, Set<String> rollback) throws IOException {
        String active = store.activationId();
        if (active == null) throw new IOException("No active catalogue generation");
        Path directory = store.generationDirectory();
        requireDirectory(directory);
        store.snapshot(active);

        var retained = new TreeSet<String>();
        retained.add(active);
        for (String identity : rollback) {
            if (retained.add(PackagePaths.requireHash(identity))) store.snapshot(identity);
        }

        var candidates = new ArrayList<Candidate>();
        var ignored = new ArrayList<Ignored>();
        try (var entries = Files.list(directory)) {
            for (Path entry : entries.sorted().toList()) {
                checkInterrupted();
                String name = entry.getFileName().toString();
                var match = DATABASE_NAME.matcher(name);
                if (!match.matches()) {
                    ignored.add(new Ignored(name, "Unrecognized generation entry"));
                    continue;
                }
                String identity = match.group(1);
                if (retained.contains(identity)) continue;
                try {
                    long bytes = regularFileSize(entry);
                    store.snapshot(identity);
                    candidates.add(new Candidate(identity, bytes));
                } catch (IOException invalid) {
                    ignored.add(new Ignored(name, invalid.getMessage()));
                }
            }
        }
        checkInterrupted();
        return new Plan(active, List.copyOf(retained), candidates, ignored);
    }

    static Report apply(CatalogueStore store, Plan plan, Deletion deletion) {
        return execute(store, plan, deletion, false);
    }

    static Report execute(CatalogueStore store, Plan plan, Deletion deletion, boolean online) {
        boolean apply = deletion != null;
        var removed = new ArrayList<String>();
        var leased = new ArrayList<String>();
        if (!apply && !online) return new Report(plan, false, false, removed, leased, null);
        for (var candidate : plan.candidates()) {
            try (var ownership = online ? CatalogueGenerationLease.collect(store.generationLock(candidate.identity())) : null) {
                checkInterrupted();
                if (!Objects.equals(store.activationId(), plan.active())) {
                    throw new IOException("Catalogue activation changed during retention");
                }
                if (!apply) continue;
                Path path = store.generationFile(candidate.identity());
                requireDirectory(path.getParent());
                if (regularFileSize(path) != candidate.bytes()) {
                    throw new IOException("Catalogue generation size changed");
                }
                store.snapshot(candidate.identity());
                checkInterrupted();
                deletion.delete(path);
                removed.add(candidate.identity());
            } catch (CatalogueFileLock.Busy busy) {
                leased.add(candidate.identity());
            } catch (IOException | IllegalArgumentException | SecurityException failure) {
                return new Report(plan, apply, online, removed, leased, new Failure(candidate.identity(), failure.getMessage()));
            }
        }
        return new Report(plan, apply, online, removed, leased, null);
    }

    private static void requireDirectory(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Catalogue generations must be a real directory");
        }
    }

    private static long regularFileSize(Path path) throws IOException {
        var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile()) throw new IOException("Generation entry is not a regular file");
        return attributes.size();
    }

    private static void checkInterrupted() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Catalogue retention interrupted");
    }
}
