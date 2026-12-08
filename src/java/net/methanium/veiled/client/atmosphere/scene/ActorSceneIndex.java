package net.methanium.veiled.client.atmosphere.scene;

import static net.methanium.veiled.client.atmosphere.scene.SceneActorGeometry.store;

import it.unimi.dsi.fastutil.ints.IntArrays;
import java.util.Arrays;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL45C;

final class ActorSceneIndex {
    private static final int WIDTH = RendererContract.SCENE_ACTOR_INDEX_WIDTH;
    private static final int STRIDE = WIDTH * 4;
    private final int[] nodes = new int[RendererContract.SCENE_ACTOR_INDEX_CAPACITY * STRIDE];
    private final int[] order = new int[RendererContract.SCENE_ACTOR_BOUNDS];
    private int count;

    boolean build(int[] rows, int actorCount) {
        count = 0;
        for (int i = 0; i < actorCount; i++) {
            int row = i + 1;
            for (int axis = 0; axis < 3; axis++) {
                float lower = bound(rows, row, axis);
                float upper = bound(rows, row, axis + 4);
                if (!Float.isFinite(lower) || !Float.isFinite(upper) || lower > upper) return false;
            }
            order[i] = row;
        }
        if (actorCount > 0) build(rows, 0, actorCount);
        return true;
    }

    private void build(int[] rows, int first, int end) {
        int offset = count++ * STRIDE;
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
            build(rows, first, middle);
            link = -count;
            build(rows, middle, end);
        }

        // A positive link is an actor row. A negative link encodes the right child of this preorder branch.
        store(nodes, offset, minX, minY, minZ, link);
        store(nodes, offset + 4, maxX, maxY, maxZ, count);
    }

    private static float bound(int[] rows, int row, int word) {
        return Float.intBitsToFloat(rows[row * SceneActorGeometry.STRIDE + word]);
    }

    static void writeAggregate(int[] rows, int row, ActorChangeJournal.Bounds bounds, Vec3 camera) {
        int offset = row * SceneActorGeometry.STRIDE;
        Arrays.fill(rows, offset, offset + SceneActorGeometry.STRIDE, 0);
        store(rows, offset, Math.nextDown((float) (bounds.minX() - camera.x)),
            Math.nextDown((float) (bounds.minY() - camera.y)), Math.nextDown((float) (bounds.minZ() - camera.z)), 0);
        store(rows, offset + 4, Math.nextUp((float) (bounds.maxX() - camera.x)),
            Math.nextUp((float) (bounds.maxY() - camera.y)), Math.nextUp((float) (bounds.maxZ() - camera.z)), 0);
        rows[offset + 8] = 1;
    }

    void writeHeader(int[] rows, int actorCount, int partCount, boolean unbounded) {
        rows[0] = actorCount;
        rows[1] = unbounded ? 1 : 0;
        rows[2] = partCount;
        rows[3] = unbounded ? 0 : count;
    }

    long uploadBytes() {
        return (long) count * STRIDE * Integer.BYTES;
    }

    void upload(int mesh) {
        if (count == 0) return;
        GL45C.glTextureSubImage2D(mesh, 0, RendererContract.SCENE_ACTOR_INDEX_COLUMN, 0, WIDTH, count,
            GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, nodes);
    }
}
