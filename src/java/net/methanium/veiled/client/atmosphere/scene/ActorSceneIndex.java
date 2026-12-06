package net.methanium.veiled.client.atmosphere.scene;

import static net.methanium.veiled.client.atmosphere.scene.SceneActorGeometry.store;

import it.unimi.dsi.fastutil.ints.IntArrays;
import java.util.BitSet;
import net.methanium.veiled.client.atmosphere.RendererContract;

final class ActorSceneIndex {
    private static final int WIDTH = RendererContract.SCENE_ACTOR_INDEX_WIDTH;
    private static final int STRIDE = WIDTH * 4;
    private final int[] nodes = new int[RendererContract.SCENE_ACTOR_INDEX_CAPACITY * STRIDE];
    private final int[] parents = new int[RendererContract.SCENE_ACTOR_INDEX_CAPACITY];
    private final int[] order = new int[RendererContract.SCENE_ACTOR_BOUNDS];
    private final int[] leaves = new int[RendererContract.SCENE_ACTOR_BOUNDS + 1];
    private final long[] keys = new long[RendererContract.SCENE_ACTOR_BOUNDS + 1];
    private final BitSet changedParents = new BitSet();
    private final ActorTextureRows textureRows = new ActorTextureRows(WIDTH, RendererContract.SCENE_ACTOR_INDEX_CAPACITY);
    private int count, slots;

    void reset() {
        count = slots = 0;
        textureRows.reset();
    }

    boolean prepare(int[] rows, int actorCount) {
        boolean membershipChanged = actorCount != slots;
        for (int i = 0; i < actorCount; i++) {
            int row = i + 1;
            for (int axis = 0; axis < 3; axis++) {
                float lower = bound(rows, row, axis);
                float upper = bound(rows, row, axis + 4);
                if (!Float.isFinite(lower) || !Float.isFinite(upper) || lower > upper) {
                    reset();
                    return false;
                }
            }
            long key = slotKey(rows, row);
            membershipChanged |= (int) key == 0 || keys[row] != key;
            keys[row] = key;
            order[i] = row;
        }
        if (membershipChanged) {
            count = 0;
            slots = actorCount;
            if (actorCount > 0) build(rows, 0, actorCount, -1);
        } else {
            refit(rows);
        }
        textureRows.prepare(nodes, count);
        return true;
    }

    private static long slotKey(int[] rows, int row) {
        int identity = row * SceneActorGeometry.STRIDE + RendererContract.SCENE_ACTOR_IDENTITY_TEXEL * 4;
        return Integer.toUnsignedLong(rows[identity]) | (long) rows[identity + 1] << Integer.SIZE;
    }

    private void build(int[] rows, int first, int end, int parent) {
        int node = count++;
        int offset = node * STRIDE;
        parents[node] = parent;
        int firstRow = order[first];
        float minX = bound(rows, firstRow, 0), minY = bound(rows, firstRow, 1), minZ = bound(rows, firstRow, 2);
        float maxX = bound(rows, firstRow, 4), maxY = bound(rows, firstRow, 5), maxZ = bound(rows, firstRow, 6);
        for (int i = first + 1; i < end; i++) {
            int row = order[i];
            minX = Math.min(minX, bound(rows, row, 0));
            minY = Math.min(minY, bound(rows, row, 1));
            minZ = Math.min(minZ, bound(rows, row, 2));
            maxX = Math.max(maxX, bound(rows, row, 4));
            maxY = Math.max(maxY, bound(rows, row, 5));
            maxZ = Math.max(maxZ, bound(rows, row, 6));
        }

        int link = firstRow;
        if (end - first > 1) {
            double dx = (double) maxX - minX, dy = (double) maxY - minY, dz = (double) maxZ - minZ;
            int axis = dx >= Math.max(dy, dz) ? 0 : dy >= dz ? 1 : 2;
            IntArrays.quickSort(order, first, end, (a, b) ->
                Double.compare((double) bound(rows, a, axis) + bound(rows, a, axis + 4),
                    (double) bound(rows, b, axis) + bound(rows, b, axis + 4)));
            int middle = (first + end) / 2;
            build(rows, first, middle, node);
            link = -count;
            build(rows, middle, end, node);
        } else {
            leaves[firstRow] = node;
        }

        // A positive link is an actor row. A negative link encodes the right child of this preorder branch.
        store(nodes, offset, minX, minY, minZ, link);
        store(nodes, offset + 4, maxX, maxY, maxZ, count);
    }

    private void refit(int[] rows) {
        changedParents.clear();
        for (int row = 1; row <= slots; row++) {
            int node = leaves[row];
            int offset = node * STRIDE;
            int source = row * SceneActorGeometry.STRIDE;
            boolean changed = false;
            for (int axis = 0; axis < 3; axis++) {
                changed |= replaceBound(offset + axis, rows[source + axis]);
                changed |= replaceBound(offset + axis + 4, rows[source + axis + 4]);
            }
            if (changed && parents[node] >= 0) changedParents.set(parents[node]);
        }
        for (int node = changedParents.length() - 1; node >= 0; node = changedParents.previousSetBit(node - 1)) {
            int offset = node * STRIDE;
            int left = (node + 1) * STRIDE;
            int right = -nodes[offset + 3] * STRIDE;
            boolean changed = false;
            for (int axis = 0; axis < 3; axis++) {
                changed |= replaceBound(offset + axis, combineBound(left + axis, right + axis, true));
                changed |= replaceBound(offset + axis + 4, combineBound(left + axis + 4, right + axis + 4, false));
            }
            if (changed && parents[node] >= 0) changedParents.set(parents[node]);
        }
    }

    private boolean replaceBound(int offset, int bound) {
        boolean changed = nodes[offset] != bound;
        nodes[offset] = bound;
        return changed;
    }

    private int combineBound(int left, int right, boolean lower) {
        float a = Float.intBitsToFloat(nodes[left]), b = Float.intBitsToFloat(nodes[right]);
        return Float.floatToRawIntBits(lower ? Math.min(a, b) : Math.max(a, b));
    }

    private static float bound(int[] rows, int row, int word) {
        return Float.intBitsToFloat(rows[row * SceneActorGeometry.STRIDE + word]);
    }

    void writeHeader(int[] rows, int actorCount, int partCount, boolean overflow) {
        rows[0] = actorCount;
        rows[1] = overflow ? 1 : 0;
        rows[2] = partCount;
        rows[3] = count;
    }

    long uploadBytes() {
        return textureRows.uploadBytes();
    }

    void upload(int mesh) {
        textureRows.upload(mesh, RendererContract.SCENE_ACTOR_INDEX_COLUMN, nodes);
    }

    void commit() {
        textureRows.commit(nodes, count);
    }
}
