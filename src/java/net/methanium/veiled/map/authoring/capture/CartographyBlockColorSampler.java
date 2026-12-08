package net.methanium.veiled.map.authoring.capture;

import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/** Resolves terrain colors on the server thread without loading chunks. */
public final class CartographyBlockColorSampler {
    interface Columns {
        int minY();
        Integer top(int x, int z);
        int color(int x, int y, int z);
    }

    public interface Sample {
        boolean advance(WorldWorkBudget budget);
        int color();
    }

    public Read begin(ServerLevel level) { return new Read(level); }

    public int sampleSurface(ServerLevel level, int x, int z) {
        return resolve(begin(level).surface(x, z));
    }

    public int sampleBelow(ServerLevel level, double x, double feetY, double z) {
        return resolve(begin(level).below(x, feetY, z));
    }

    private static int resolve(Sample sample) {
        sample.advance(new WorldWorkBudget(() -> 0L, 1, Integer.MAX_VALUE, 1));
        return sample.color();
    }

    public static final class Read implements Columns {
        private final ServerLevel level;
        private final ChunkReads<LevelChunk> chunks;

        private Read(ServerLevel level) {
            this.level = level;
            chunks = new ChunkReads<>(packed ->
                level.getChunkSource().getChunkNow(ChunkPos.getX(packed), ChunkPos.getZ(packed)),
                () -> EditorWorldMutationTracker.chunkReadinessRevision(level));
        }

        public Sample surface(int x, int z) { return new ColumnSample(this, x, z, level.getMaxY() - 1); }

        public Sample below(double x, double feetY, double z) {
            return new ColumnSample(this, Mth.floor(x), Mth.floor(z),
                Math.min(Mth.floor(feetY - 0.01), level.getMaxY() - 1));
        }

        public boolean validate(WorldWorkBudget budget) {
            requireServerThread();
            return chunks.validate(budget);
        }

        public void resumeSampling() { chunks.resumeSampling(); }

        @Override public int minY() { return level.getMinY(); }

        @Override
        public Integer top(int x, int z) {
            var chunk = chunk(x, z);
            if (chunk == null) return null;
            int limit = Level.MAX_LEVEL_SIZE;
            if (x < -limit || x >= limit || z < -limit || z >= limit) return level.getSeaLevel();
            if (!chunk.hasPrimedHeightmap(Heightmap.Types.WORLD_SURFACE)) return level.getMaxY() - 1;
            return chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        }

        @Override
        public int color(int x, int y, int z) {
            var chunk = chunk(x, z);
            if (chunk == null) throw stale();
            var position = new BlockPos(x, y, z);
            var state = chunk.getBlockState(position);
            if (state.isAir()) return -1;
            var color = state.getMapColor(level, position);
            return color == MapColor.NONE ? -1 : color.col;
        }

        private LevelChunk chunk(int x, int z) {
            requireServerThread();
            return chunks.observe(ChunkPos.pack(x >> 4, z >> 4));
        }

        private void requireServerThread() {
            if (!level.getServer().isSameThread()) throw new IllegalStateException("Terrain capture requires the server thread");
        }
    }

    static final class ChunkReads<T> {
        private final LongFunction<T> ready;
        private final LongSupplier readiness;
        private final Map<Long, WeakReference<T>> chunks = new LinkedHashMap<>();
        private Iterator<Map.Entry<Long, WeakReference<T>>> checking;
        private long checkedRevision;

        ChunkReads(LongFunction<T> ready, LongSupplier readiness) {
            this.ready = ready;
            this.readiness = readiness;
        }

        T observe(long packed) {
            var current = ready.apply(packed);
            if (chunks.containsKey(packed)) requireSame(chunks.get(packed), current);
            else chunks.put(packed, current == null ? null : new WeakReference<>(current));
            return current;
        }

        boolean validate(WorldWorkBudget budget) {
            long revision = readiness.getAsLong();
            if (checking == null || checkedRevision != revision) {
                checking = chunks.entrySet().iterator();
                checkedRevision = revision;
            }
            while (checking.hasNext()) {
                if (!budget.tryProbe()) return false;
                var entry = checking.next();
                requireSame(entry.getValue(), ready.apply(entry.getKey()));
            }
            return readiness.getAsLong() == checkedRevision;
        }

        void resumeSampling() { checking = null; }

        private static <T> void requireSame(WeakReference<T> observed, T current) {
            if (observed == null ? current != null : current == null || observed.get() != current) throw stale();
        }
    }

    static final class ColumnSample implements Sample {
        private final Columns columns;
        private final int x, z, maxY;
        private int y, surfaceHeight, surfaceColor, result;
        private boolean readingNorth, startedColumn, complete;

        ColumnSample(Columns columns, int x, int z, int maxY) {
            this.columns = columns;
            this.x = x;
            this.z = z;
            this.maxY = maxY;
        }

        @Override
        public boolean advance(WorldWorkBudget budget) {
            while (!complete) {
                int columnZ = readingNorth ? z - 1 : z;
                if (!startedColumn) {
                    if (!budget.tryProbe()) return false;
                    Integer height = columns.top(x, columnZ);
                    if (height == null) {
                        if (!readingNorth) throw VeiledOperationException.translated("screen.veiled.cartography.terrain_unloaded");
                        complete(0);
                        break;
                    }
                    y = Math.min(maxY, height);
                    startedColumn = true;
                }
                if (y < columns.minY()) {
                    if (!readingNorth) throw VeiledOperationException.translated("screen.veiled.cartography.terrain_no_color");
                    complete(0);
                    break;
                }
                if (!budget.tryProbe()) return false;
                int color = columns.color(x, y, columnZ);
                if (color == -1) {
                    y--;
                    continue;
                }
                if (readingNorth) {
                    complete(surfaceHeight - y);
                } else {
                    surfaceHeight = y;
                    surfaceColor = color;
                    readingNorth = true;
                    startedColumn = false;
                }
            }
            return true;
        }

        private void complete(int heightDifference) {
            double brightness = 1 + Mth.clamp(heightDifference, -2, 2) * 0.12;
            int red = Math.min(255, (int) (((surfaceColor >> 16) & 255) * brightness));
            int green = Math.min(255, (int) (((surfaceColor >> 8) & 255) * brightness));
            int blue = Math.min(255, (int) ((surfaceColor & 255) * brightness));
            result = 0xFF000000 | red << 16 | green << 8 | blue;
            complete = true;
        }

        @Override
        public int color() {
            if (!complete) throw new IllegalStateException("Terrain sample is incomplete");
            return result;
        }
    }

    private static VeiledOperationException stale() {
        return VeiledOperationException.translated("error.veiled.map.editor_action_stale");
    }
}
