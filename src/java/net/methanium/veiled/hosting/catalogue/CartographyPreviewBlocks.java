package net.methanium.veiled.hosting.catalogue;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.LinkedHashMap;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;

final class CartographyPreviewBlocks implements CartographyArchive.Source {
    private static final int CACHE_BLOCKS = 16;
    private final CartographyPreviewPages.Root root;
    private final Fetch fetch;
    private final LinkedHashMap<Integer, byte[]> cache = new LinkedHashMap<>(CACHE_BLOCKS, .75f, true);
    private IOException invalidProof;
    private boolean closed;

    @FunctionalInterface
    interface Fetch {
        byte[] get(int block, int maximumBytes) throws IOException, InterruptedException;
    }

    CartographyPreviewBlocks(CartographyPreviewPages.Root root, Fetch fetch) {
        this.root = root;
        this.fetch = fetch;
    }

    @Override public void read(long offset, byte[] target, int start, int length) throws IOException {
        while (length != 0) {
            int block = Math.toIntExact(offset / CartographyPreviewPages.BLOCK_BYTES);
            int within = (int) (offset % CartographyPreviewPages.BLOCK_BYTES);
            byte[] bytes = block(block);
            int count = Math.min(length, bytes.length - within);
            System.arraycopy(bytes, within, target, start, count);
            offset += count;
            start += count;
            length -= count;
        }
    }

    private byte[] block(int block) throws IOException {
        synchronized (this) {
            requireReadable();
            var previous = cache.get(block);
            if (previous != null) return previous;
        }
        byte[] response;
        try {
            int maximum = CartographyPreviewPages.responseBytes(root, block);
            response = fetch.get(block, maximum);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            var failure = new InterruptedIOException("Cartography preview read interrupted");
            failure.initCause(cancelled);
            throw failure;
        }
        byte[] bytes;
        try {
            bytes = CartographyPreviewPages.verify(root, block, response);
        } catch (IOException invalid) {
            synchronized (this) {
                invalidProof = invalid;
                cache.clear();
            }
            throw invalid;
        }
        synchronized (this) {
            requireReadable();
            cache.put(block, bytes);
            if (cache.size() > CACHE_BLOCKS) cache.pollFirstEntry();
        }
        return bytes;
    }

    private void requireReadable() throws IOException {
        if (closed) throw new IOException("Cartography preview closed");
        if (invalidProof != null) throw invalidProof;
    }

    @Override public synchronized void close() {
        closed = true;
        cache.clear();
    }
}
