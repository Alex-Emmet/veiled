package net.methanium.veiled.client.atmosphere.scene;

import net.methanium.veiled.client.atmosphere.RendererContract;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL45C;

final class ActorJournalUpload {
    private static final int WIDTH = RendererContract.SCENE_ACTOR_INDEX_WIDTH;
    private static final int STRIDE = WIDTH * 4;
    private static final int CAPACITY = RendererContract.SCENE_ACTOR_JOURNAL_CAPACITY;
    private static final int MAX_SEQUENCE = RendererContract.REFLECTION_EXACT_INTEGER;
    private static final int WORLD_LIMIT = RendererContract.REFLECTION_WORLD_CELL_LIMIT;
    private static final int HALF_RANGE = (RendererContract.REFLECTION_DEPENDENCY_AXIS_MASK + 1) / 2;
    private static final int RECENTER_MARGIN = HALF_RANGE / 2;

    private final int[] rows = new int[(CAPACITY + 1) * STRIDE];
    private ActorChangeJournal changes = new ActorChangeJournal(CAPACITY);
    private ActorChangeJournal.Snapshot proposedChanges;
    private Origin origin, proposedOrigin;
    private long epoch;
    private int count;
    private boolean complete, capturePublished, followsPublication;

    private record Origin(int x, int y, int z, long baseRevision) {
        boolean containsCamera(int cameraX, int cameraY, int cameraZ) {
            return Math.abs(cameraX - (x + HALF_RANGE)) <= RECENTER_MARGIN
                && Math.abs(cameraY - (y + HALF_RANGE)) <= RECENTER_MARGIN
                && Math.abs(cameraZ - (z + HALF_RANGE)) <= RECENTER_MARGIN;
        }
    }

    void reset() {
        changes = new ActorChangeJournal(CAPACITY);
        origin = null;
        complete = capturePublished = false;
        epoch++;
    }

    void begin() {
        followsPublication = capturePublished;
        capturePublished = false;
        changes.begin();
    }

    void skip() {
        capturePublished = false;
    }

    boolean add(int actor, ActorChangeJournal.Bounds bounds, boolean unchanged) {
        return changes.add(actor, bounds, followsPublication && unchanged);
    }

    long revision() { return changes.revision(); }

    boolean unchangedSince(long revision) { return complete && changes.unchangedSince(revision); }

    boolean followsCompletePublication() { return followsPublication && complete; }

    void prepare(boolean complete, Vec3 camera) {
        proposedChanges = changes.propose(complete);
        var publication = proposedChanges;
        count = 0;
        proposedOrigin = null;
        rows[6] = 0;
        rows[7] = RendererContract.ABI;
        if (!encodableCamera(camera.x) || !encodableCamera(camera.y) || !encodableCamera(camera.z)) return;

        int x = (int) Math.floor(camera.x), y = (int) Math.floor(camera.y), z = (int) Math.floor(camera.z);
        proposedOrigin = origin;
        if (origin == null || !origin.containsCamera(x, y, z) || publication.revision() - origin.baseRevision() > MAX_SEQUENCE) {
            proposedOrigin = new Origin(x - HALF_RANGE, y - HALF_RANGE, z - HALF_RANGE, publication.revision() - 1);
        }
        long base = proposedOrigin.baseRevision();
        rows[0] = proposedOrigin.x();
        rows[1] = proposedOrigin.y();
        rows[2] = proposedOrigin.z();
        rows[3] = (int) (publication.revision() - base);
        rows[4] = (int) Math.max(0, publication.oldestRetained() - base);
        rows[5] = 0;
        if (!publication.complete()) return;

        for (var region : publication.regions()) {
            if (region.revision() <= base) continue;
            if (!writeRegion((count + 1) * STRIDE, region, base)) {
                count = 0;
                return;
            }
            count++;
        }
        rows[5] = count;
        rows[6] = 1;
    }

    private static boolean encodableCamera(double coordinate) {
        return Double.isFinite(coordinate) && Math.abs(coordinate) <= WORLD_LIMIT - HALF_RANGE;
    }

    private boolean writeRegion(int offset, ActorChangeJournal.ChangedRegion region, long base) {
        var bound = region.bounds();
        double x0 = Math.floor(bound.minX()), y0 = Math.floor(bound.minY()), z0 = Math.floor(bound.minZ());
        double x1 = Math.ceil(bound.maxX()), y1 = Math.ceil(bound.maxY()), z1 = Math.ceil(bound.maxZ());
        if (Math.min(x0, Math.min(y0, z0)) < -WORLD_LIMIT || Math.max(x1, Math.max(y1, z1)) > WORLD_LIMIT) return false;
        rows[offset] = (int) x0;
        rows[offset + 1] = (int) y0;
        rows[offset + 2] = (int) z0;
        rows[offset + 3] = (int) (region.revision() - base);
        rows[offset + 4] = (int) x1;
        rows[offset + 5] = (int) y1;
        rows[offset + 6] = (int) z1;
        rows[offset + 7] = region.actor();
        return true;
    }

    long uploadBytes() {
        return (long) (count + 1) * STRIDE * Integer.BYTES;
    }

    void upload(int mesh) {
        GL45C.glTextureSubImage2D(mesh, 0, RendererContract.SCENE_ACTOR_INDEX_COLUMN,
            RendererContract.SCENE_ACTOR_JOURNAL_START, WIDTH, count + 1,
            GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, rows);
    }

    void commit() {
        changes.commit(proposedChanges);
        if (origin != proposedOrigin) epoch++;
        origin = proposedOrigin;
        complete = rows[6] != 0;
        capturePublished = true;
    }

    long epoch() { return epoch; }

    boolean complete() { return complete; }

    String captureStatus() {
        return " actorRevision=" + changes.revision() + " actorChanges=" + changes.retainedChanges();
    }
}
