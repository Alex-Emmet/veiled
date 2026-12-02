package net.methanium.veiled.infrastructure.world.storage;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

public final class CancellationInputStream extends FilterInputStream {
    private final Runnable checkpoint;

    public CancellationInputStream(InputStream input, Runnable checkpoint) {
        super(Objects.requireNonNull(input));
        this.checkpoint = Objects.requireNonNull(checkpoint);
    }

    @Override
    public int read() throws IOException {
        checkpoint.run();
        int byteValue = in.read();
        checkpoint.run();
        return byteValue;
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, target.length);
        checkpoint.run();
        int bytesRead = in.read(target, offset, Math.min(length, 65536));
        checkpoint.run();
        return bytesRead;
    }

    @Override
    public long skip(long length) throws IOException {
        checkpoint.run();
        long skipped = in.skip(length);
        checkpoint.run();
        return skipped;
    }
}
