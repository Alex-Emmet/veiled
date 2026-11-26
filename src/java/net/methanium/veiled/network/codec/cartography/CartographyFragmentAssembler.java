package net.methanium.veiled.network.codec.cartography;

import static net.methanium.veiled.hosting.catalogue.archive.PackageHashes.sha256Digest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HexFormat;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.payload.cartography.CartographyManifestPayload;

public final class CartographyFragmentAssembler implements AutoCloseable {
    private final BitSet received = new BitSet();
    private final int length;
    private final int fragments;
    private final String hash;
    private CartographyFrameStore store;
    private boolean closed;

    public CartographyFragmentAssembler(String hash, int length, int fragments) {
        CartographyManifestPayload.validate(hash, length, fragments, 0);
        this.hash = hash;
        this.length = length;
        this.fragments = fragments;
    }

    public boolean accept(int index, byte[] fragment) {
        if (closed) throw new IllegalArgumentException("Cartography transfer is closed");
        if (index < 0 || index >= fragments) throw new IllegalArgumentException("Invalid fragment index");
        int offset = index * CartographyLimits.FRAGMENT_BYTES;
        if (fragment.length != Math.min(CartographyLimits.FRAGMENT_BYTES, length - offset)) {
            throw new IllegalArgumentException("Invalid fragment length");
        }
        try {
            if (store == null) store = new CartographyFrameStore();
            if (received.get(index)) {
                if (!Arrays.equals(store.read(offset, fragment.length), fragment)) {
                    throw new IllegalArgumentException("Conflicting fragment");
                }
            } else {
                store.write(offset, fragment);
                received.set(index);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return received.cardinality() == fragments;
    }

    public CartographyDefinition decode() {
        if (received.cardinality() != fragments || store == null) throw new IllegalArgumentException("Incomplete cartography transfer");
        try {
            var digest = sha256Digest();
            var input = store.input(0, length);
            byte[] block = new byte[CartographyLimits.FRAGMENT_BYTES];
            for (int count; (count = input.read(block)) >= 0;) digest.update(block, 0, count);
            if (!HexFormat.of().formatHex(digest.digest()).equals(hash)) {
                throw new IllegalArgumentException("Cartography hash mismatch");
            }
            var document = CartographyCodec.readStored(store, length);
            store = null;
            return document;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } finally {
            close();
        }
    }

    @Override
    public void close() {
        closed = true;
        var pending = store;
        store = null;
        if (pending != null) pending.close();
    }
}
