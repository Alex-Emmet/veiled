package net.methanium.veiled.client.atmosphere.scene;

import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.BitSet;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL45C;

final class ActorTextureRows {
    private final int width, stride;
    private final int[] published;
    private final BitSet dirty = new BitSet();
    private IntBuffer transfer;
    private int publishedRows;

    ActorTextureRows(int width, int capacity) {
        this.width = width;
        stride = width * 4;
        published = new int[stride * capacity];
    }

    void reset() {
        publishedRows = 0;
        dirty.clear();
    }

    void prepare(int[] rows, int count) {
        dirty.clear();
        for (int row = 0; row < Math.min(publishedRows, count); row++) {
            int offset = row * stride;
            if (!Arrays.equals(rows, offset, offset + stride, published, offset, offset + stride)) dirty.set(row);
        }
        if (count > publishedRows) dirty.set(publishedRows, count);
    }

    long uploadBytes() {
        return (long) dirty.cardinality() * stride * Integer.BYTES;
    }

    void upload(int texture, int column, int[] rows) {
        for (int first = dirty.nextSetBit(0); first >= 0;) {
            int end = dirty.nextClearBit(first);
            int length = (end - first) * stride;
            if (transfer == null || transfer.capacity() < length) transfer = BufferUtils.createIntBuffer(length);
            transfer.clear().put(rows, first * stride, length).flip();
            GL45C.glTextureSubImage2D(texture, 0, column, first, width, end - first,
                GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, transfer);
            first = dirty.nextSetBit(end);
        }
    }

    void commit(int[] rows, int count) {
        for (int first = dirty.nextSetBit(0); first >= 0;) {
            int end = dirty.nextClearBit(first);
            int offset = first * stride;
            System.arraycopy(rows, offset, published, offset, (end - first) * stride);
            first = dirty.nextSetBit(end);
        }
        publishedRows = count;
    }
}
