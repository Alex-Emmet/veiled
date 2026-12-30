package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.zip.DataFormatException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.direction.PieceBytes;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;

/** Downloaded pieces on disk, named by their hash. Several game instances may share the directory. */
final class ClientNavigationCache {
    private static final String SUFFIX = ".piece", UNFINISHED = ".part";
    private static final Duration ABANDONED = Duration.ofDays(1);

    private record Entry(Path path, long bytes, FileTime used) {}

    private final Path directory;
    private final Callable<Long> loadLimit;
    private long limit = -1, stored;

    ClientNavigationCache(Path directory, Callable<Long> loadLimit) {
        this.directory = directory;
        this.loadLimit = loadLimit;
    }

    /** The expanded piece, or null if it is not cached. A damaged piece is deleted, so it gets downloaded again. */
    byte[] load(String hash, int rawBytes) {
        if (!enabled()) return null;
        var path = path(hash);
        try {
            byte[] compressed;
            try (var input = Files.newInputStream(path)) {
                compressed = input.readNBytes(NavigationFragmentLayout.MAX_PIECE_BYTES + 1);
            }
            if (compressed.length > NavigationFragmentLayout.MAX_PIECE_BYTES) throw new DataFormatException("Oversized piece");
            var raw = PieceBytes.expand(compressed, rawBytes);
            if (!PieceBytes.hash(raw).equals(hash)) throw new DataFormatException("Piece differs from its hash");
            try { Files.setLastModifiedTime(path, FileTime.from(Instant.now())); }
            catch (IOException failure) { Veiled.LOGGER.debug("Cannot update navigation piece age {}", hash, failure); }
            return raw;
        } catch (NoSuchFileException missing) {
            return null;
        } catch (DataFormatException damaged) {
            Veiled.LOGGER.warn("Discarding damaged navigation piece {}", hash);
            delete(path);
        } catch (IOException failure) {
            Veiled.LOGGER.debug("Cannot read navigation piece {}", hash, failure);
        }
        return null;
    }

    /** Keeps a verified piece. A full or read-only disk only costs another download later. */
    void store(String hash, byte[] compressed) {
        if (!enabled() || compressed.length > limit) return;
        var path = path(hash);
        var unfinished = path.resolveSibling(UUID.randomUUID() + UNFINISHED);
        try {
            Files.createDirectories(path.getParent());
            Files.write(unfinished, compressed);
            synchronized (this) {
                long previous;
                try { previous = Files.size(path); }
                catch (NoSuchFileException missing) { previous = 0; }
                Files.move(unfinished, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                stored += compressed.length - previous;
                if (stored > limit) clean();
            }
        } catch (IOException failure) {
            Veiled.LOGGER.debug("Cannot store navigation piece {}", hash, failure);
            delete(unfinished);
        }
    }

    private synchronized boolean enabled() {
        if (limit < 0) {
            try {
                limit = loadLimit.call();
            } catch (Exception failure) {
                Veiled.LOGGER.warn("Invalid navigation cache settings. Nothing will be cached", failure);
                limit = 0;
            }
            clean();
        }
        return limit > 0;
    }

    /** Deletes the pieces that were used longest ago until the rest fits, with some room for the next ones. */
    private void clean() {
        var entries = new ArrayList<Entry>();
        try (var files = Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) ? Files.walk(directory, 2) : java.util.stream.Stream.<Path>empty()) {
            for (var path : (Iterable<Path>) files::iterator) {
                var name = path.getFileName().toString();
                if (!name.endsWith(SUFFIX) && !name.endsWith(UNFINISHED)) continue;
                try {
                    var entry = new Entry(path, Files.size(path), Files.getLastModifiedTime(path));
                    if (name.endsWith(SUFFIX)) entries.add(entry);
                    else if (entry.used().toInstant().isBefore(Instant.now().minus(ABANDONED))) delete(path);
                } catch (NoSuchFileException ignored) {
                    // Another game instance cleaned up first.
                }
            }
        } catch (IOException | java.io.UncheckedIOException failure) {
            Veiled.LOGGER.debug("Cannot clean the navigation cache", failure);
        }
        stored = entries.stream().mapToLong(Entry::bytes).sum();
        if (stored <= limit) return;
        entries.sort(Comparator.comparing(Entry::used));
        for (var entry : entries) {
            if (stored <= limit / 10 * 9) return;
            if (delete(entry.path())) stored -= entry.bytes();
        }
    }

    private Path path(String hash) { return directory.resolve(hash.substring(0, 2)).resolve(hash + SUFFIX); }

    private static boolean delete(Path path) {
        try {
            Files.deleteIfExists(path);
            return true;
        } catch (IOException failure) {
            Veiled.LOGGER.debug("Cannot delete {}", path, failure);
            return false;
        }
    }
}
