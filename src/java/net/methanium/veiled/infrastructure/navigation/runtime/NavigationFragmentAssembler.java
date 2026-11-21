package net.methanium.veiled.infrastructure.navigation.runtime;

import java.io.IOException;
import java.util.BitSet;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAdmission;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import static net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData.FRAGMENT_BYTES;

public final class NavigationFragmentAssembler implements AutoCloseable {
    private final int length, count;
    private final NavigationBytes.Buffer buffer;
    private final BitSet fragments;
    private int received;

    public NavigationFragmentAssembler(int length, int count, NavigationAdmission admission, Runnable evictOptional) throws IOException {
        if (length <= 0 || length > NavigationArtifactCodec.MAX_BYTES || count != (length + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES)
            throw new IllegalArgumentException("Invalid transfer bounds");
        this.length = length;
        this.count = count;
        fragments = new BitSet(count);
        buffer = NavigationBytes.allocate(length, admission, evictOptional);
    }

    public boolean accept(int index, byte[] bytes) {
        if (index < 0 || index >= count || bytes.length != Math.min(FRAGMENT_BYTES, length - index * FRAGMENT_BYTES))
            throw new IllegalArgumentException("Invalid fragment length or index");
        int offset = index * FRAGMENT_BYTES;
        if (fragments.get(index)) {
            if (!buffer.matches(offset, bytes)) throw new IllegalArgumentException("Conflicting fragment");
        } else {
            buffer.copy(offset, bytes);
            fragments.set(index);
            received++;
        }
        return received == count;
    }

    public NavigationBytes finish() {
        if (received != count) throw new IllegalStateException("Incomplete navigation transfer");
        return buffer.seal();
    }

    @Override
    public void close() {
        buffer.close();
    }
}
