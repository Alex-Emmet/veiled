package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.ints.IntArrays;
import java.nio.IntBuffer;
import net.methanium.veiled.client.atmosphere.RendererContract;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL45C;

final class SceneActorGeometry {
    static final int WIDTH = RendererContract.SCENE_ACTOR_ROW_WIDTH;
    static final int STRIDE = WIDTH * 4;
    static final int CAPACITY = RendererContract.SCENE_ACTOR_TRIANGLES;
    private static final int NODE_WORDS = RendererContract.SCENE_ACTOR_NODE_WORDS;
    private static final int LEAF_TRIANGLES = 16;

    final int[] rows = new int[CAPACITY * STRIDE];
    private final int[] order = new int[CAPACITY];
    private final float[] bounds = new float[CAPACITY * 6];
    private final int[] reorder = new int[CAPACITY * STRIDE];

    // Every non-root leaf covers at least eight triangles.
    private final int[] tree = new int[CAPACITY * 2];
    private final IntBuffer upload = BufferUtils.createIntBuffer(CAPACITY * STRIDE);
    int count;
    private int nodes, dirtyFirst;

    record Root(int left, int right, Bounds bounds) {}

    record Bounds(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {}

    void clear() {
        count = nodes = dirtyFirst = 0;
    }

    int append(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz) {
        int triangle = count++;
        dirtyFirst = Math.min(dirtyFirst, triangle);
        int start = triangle * 6;
        bounds[start] = Math.min(ax, Math.min(bx, cx));
        bounds[start + 1] = Math.min(ay, Math.min(by, cy));
        bounds[start + 2] = Math.min(az, Math.min(bz, cz));
        bounds[start + 3] = Math.max(ax, Math.max(bx, cx));
        bounds[start + 4] = Math.max(ay, Math.max(by, cy));
        bounds[start + 5] = Math.max(az, Math.max(bz, cz));
        return triangle * STRIDE;
    }

    Root finish(int first) {
        for (int triangle = first; triangle < count; triangle++) {
            order[triangle] = triangle;
        }
        var extent = bounds(first, count);
        if (count - first <= LEAF_TRIANGLES) return new Root(first, first - count, extent);

        int firstWord = nodes * NODE_WORDS;
        int middle = split(first, count, extent);
        int left = build(first, middle), right = build(middle, count);
        for (int triangle = first; triangle < count; triangle++) {
            System.arraycopy(rows, order[triangle] * STRIDE, reorder, (triangle - first) * STRIDE, STRIDE);
        }
        System.arraycopy(reorder, 0, rows, first * STRIDE, (count - first) * STRIDE);

        // Triangle texels 1, 3 and 5 reserve their final word for tree data.
        dirtyFirst = Math.min(dirtyFirst, firstWord / 3);
        for (int word = firstWord; word < nodes * NODE_WORDS; word++) {
            rows[word / 3 * STRIDE + 7 + (word % 3) * 8] = tree[word];
        }
        return new Root(left, right, extent);
    }

    private Bounds bounds(int first, int end) {
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int i = first; i < end; i++) {
            int offset = order[i] * 6;
            minX = Math.min(minX, bounds[offset]);
            minY = Math.min(minY, bounds[offset + 1]);
            minZ = Math.min(minZ, bounds[offset + 2]);
            maxX = Math.max(maxX, bounds[offset + 3]);
            maxY = Math.max(maxY, bounds[offset + 4]);
            maxZ = Math.max(maxZ, bounds[offset + 5]);
        }
        return new Bounds(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private int build(int first, int end) {
        int node = nodes++;
        var extent = bounds(first, end);
        int left = first, right = first - end;
        if (end - first > LEAF_TRIANGLES) {
            int middle = split(first, end, extent);
            left = build(first, middle);
            right = build(middle, end);
        }
        int offset = node * NODE_WORDS;
        store(tree, offset, Math.nextDown(extent.minX), Math.nextDown(extent.minY), Math.nextDown(extent.minZ), left);
        store(tree, offset + 4, Math.nextUp(extent.maxX), Math.nextUp(extent.maxY), Math.nextUp(extent.maxZ), right);
        return node;
    }

    private int split(int first, int end, Bounds extent) {
        float dx = extent.maxX - extent.minX, dy = extent.maxY - extent.minY, dz = extent.maxZ - extent.minZ;
        int axis = dx >= Math.max(dy, dz) ? 0 : dy >= dz ? 1 : 2;
        IntArrays.quickSort(order, first, end, (a, b) ->
            Float.compare(bounds[a * 6 + axis] + bounds[a * 6 + axis + 3],
                bounds[b * 6 + axis] + bounds[b * 6 + axis + 3]));
        return (first + end) / 2;
    }

    long uploadBytes() {
        return (long) Math.max(0, count - dirtyFirst) * STRIDE * Integer.BYTES;
    }

    void upload(int texture, int x, int y) {
        int length = count - dirtyFirst;
        if (length <= 0) return;
        upload.clear().put(rows, dirtyFirst * STRIDE, length * STRIDE).flip();
        GL45C.glTextureSubImage2D(texture, 0, x, y + dirtyFirst, WIDTH, length,
            GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, upload);
        dirtyFirst = count;
    }

    static void store(int[] data, int offset, float x, float y, float z, int w) {
        data[offset] = Float.floatToRawIntBits(x);
        data[offset + 1] = Float.floatToRawIntBits(y);
        data[offset + 2] = Float.floatToRawIntBits(z);
        data[offset + 3] = w;
    }
}
