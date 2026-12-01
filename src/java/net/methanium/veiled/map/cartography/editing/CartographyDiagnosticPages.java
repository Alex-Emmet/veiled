package net.methanium.veiled.map.cartography.editing;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

public final class CartographyDiagnosticPages implements AutoCloseable {
    private Snapshot current;

    public Set<String> invalid(CartographyDefinition book, List<String> ids, Runnable checkpoint) {
        try {
            if (current == null || current.book != book) {
                var ready = build(book, checkpoint);
                if (current != null) retire(current);
                current = ready;
            }
            var invalid = new HashSet<String>();
            for (var id : ids) {
                int ordinal = book.indexedPages().pageOrdinal(id);
                if (ordinal >= 0 && current.invalid(ordinal)) invalid.add(id);
            }
            return Set.copyOf(invalid);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not read cartography diagnostics", failure);
        }
    }

    private static Snapshot build(CartographyDefinition book, Runnable checkpoint) throws IOException {
        var path = Files.createTempFile("veiled-cartography-diagnostics-", ".pages");
        Snapshot snapshot = null;
        try {
            snapshot = new Snapshot(book, path, new RandomAccessFile(path.toFile(), "rw"));
            var opened = snapshot;
            opened.flags.setLength(book.pages().size());
            new CartographyValidator().validateTo(book, checkpoint, issue ->
                opened.mark(CartographyIssueTarget.pageOrdinal(book, issue.path())));
            return opened;
        } catch (IOException | RuntimeException | Error failure) {
            if (snapshot == null) {
                DetachedStorageDrain.releaseAfterRetrying("Unopened cartography diagnostics", CompletableFuture.completedFuture(null),
                    () -> Files.deleteIfExists(path));
            } else retire(snapshot);
            throw failure;
        }
    }

    private static void retire(Snapshot snapshot) {
        DetachedStorageDrain.releaseAfterRetrying("Cartography diagnostics", CompletableFuture.completedFuture(null), snapshot);
    }

    @Override public void close() throws IOException {
        if (current != null) {
            current.close();
            current = null;
        }
    }

    private record Snapshot(CartographyDefinition book, Path path, RandomAccessFile flags) implements AutoCloseable {
        void mark(int page) {
            if (page < 0) return;
            try {
                flags.seek(page);
                flags.writeByte(1);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        boolean invalid(int page) throws IOException {
            flags.seek(page);
            return flags.readUnsignedByte() != 0;
        }

        @Override public void close() throws IOException {
            flags.close();
            Files.deleteIfExists(path);
        }
    }
}
