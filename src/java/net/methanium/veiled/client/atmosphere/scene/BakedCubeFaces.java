package net.methanium.veiled.client.atmosphere.scene;

import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_CAPACITY;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_CORNERS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_GENERATION_MASK;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_ALBEDO;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_BOUNDS_MAX;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_BOUNDS_MIN;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_CUTOUT;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_HEADER;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_MAX_QUADS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_PATCH;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_PLANAR_OVERLAY;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_PLANAR_OVERLAY_TINTED;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_PLANAR_VALID;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_QUAD_SPRITE_MAX;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_QUAD_SPRITE_MIN;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_QUAD_TEXELS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_TINTED;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_TRANSLUCENT_CUBE;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_WIDTH;

import com.google.common.hash.Hasher;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.block.dispatch.WeightedVariants;
import net.minecraft.client.renderer.block.dispatch.multipart.MultiPartModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.SimpleModelWrapper;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.methanium.veiled.client.atmosphere.MaterialSpritePixels;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL45C;

final class BakedCubeFaces implements AutoCloseable {
    private static final int COMPONENTS = 4;
    private static final int MAX_PENDING = 32;
    private static final int CACHE_CAPACITY = 4 * SCENE_CUBE_CAPACITY;
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final int ROW_SIZE = SCENE_TERRAIN_WIDTH * COMPONENTS;

    private final Map<BlockStateModel, Integer> singleModels = new IdentityHashMap<>();
    private final Map<List<BlockStateModelPart>, Integer> combinations = new HashMap<>();
    private final List<BlockStateModelPart> parts = new ArrayList<>();
    private final RandomSource random = RandomSource.create(0);

    private final ThreadPoolExecutor compiler = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(MAX_PENDING), Thread.ofPlatform().daemon().name("veiled-terrain-mesh").factory());
    private final Map<List<BlockStateModelPart>, Future<Compiled>> pending = new LinkedHashMap<>();
    private final int[] data = new int[SCENE_CUBE_CAPACITY * ROW_SIZE];
    private final int[] leases = new int[SCENE_CUBE_CAPACITY];
    private final long[] lastUsed = new long[SCENE_CUBE_CAPACITY];
    private final BitSet animated = new BitSet(SCENE_CUBE_CAPACITY);
    private final BitSet dirty = new BitSet(SCENE_CUBE_CAPACITY);
    private final int[] overhangs = new int[SCENE_CUBE_CAPACITY];
    private long useCounter;
    private int count, revision;

    int index(BlockStateModel model, long seed) {
        Class<?> type = model.getClass();
        boolean single = type == SingleVariant.class;
        if (!single && type != WeightedVariants.class && type != MultiPartModel.class) return 0;
        if (single) {
            var cached = singleModels.get(model);
            if (cached != null) return touch(cached);
        }

        random.setSeed(seed);
        parts.clear();
        model.collectParts(random, parts);
        var cached = combinations.get(parts);
        int index = cached == null ? request() : cached;
        if (index >= 0 && single && singleModels.size() < CACHE_CAPACITY) singleModels.put(model, index);
        return touch(index);
    }

    private int request() {
        if (pending.containsKey(parts) || pending.size() >= MAX_PENDING) return -1;

        var key = List.copyOf(parts);
        var captured = capture();
        if (captured == null) {
            if (combinations.size() < CACHE_CAPACITY) combinations.put(key, 0);
            return 0;
        }
        pending.put(key, compiler.submit(() -> compile(captured)));
        return -1;
    }

    int publishCompleted() {
        for (var it = pending.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            if (!entry.getValue().isDone()) continue;
            Compiled compiled;
            try {
                compiled = entry.getValue().get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while collecting completed terrain geometry", interrupted);
            } catch (ExecutionException failed) {
                throw new IllegalStateException("Unable to compile terrain geometry", failed.getCause());
            }
            if (compiled == null) {
                if (combinations.size() < CACHE_CAPACITY) combinations.put(entry.getKey(), 0);
                it.remove();
                revision++;
                continue;
            }
            int row = freeRow();
            if (row < 0) break;

            int header = offset(0, SCENE_TERRAIN_HEADER);
            compiled.row()[header + 2] = (generation(row + 1) + 1) & SCENE_CUBE_GENERATION_MASK;
            System.arraycopy(compiled.row(), 0, data, row * ROW_SIZE, ROW_SIZE);
            animated.set(row, compiled.animated());
            overhangs[row] = compiled.overhangs();
            dirty.set(row);
            lastUsed[row] = ++useCounter;
            if (combinations.size() == CACHE_CAPACITY) combinations.values().removeIf(value -> value == 0);
            combinations.put(entry.getKey(), row + 1);
            it.remove();
            revision++;
        }
        return revision;
    }

    private int touch(int index) {
        if (index > 0) lastUsed[index - 1] = ++useCounter;
        return index;
    }

    int cullFaces(int index) {
        return index == 0 ? 0 : data[offset(index - 1, SCENE_TERRAIN_HEADER) + 1] & 63;
    }

    int tintIndex(int index) {
        return index == 0 ? -1 : data[offset(index - 1, SCENE_TERRAIN_HEADER) + 3];
    }

    int generation(int index) {
        return index == 0 ? 0 : data[offset(index - 1, SCENE_TERRAIN_HEADER) + 2];
    }

    int overhangFaces(int index) {
        return index == 0 ? 0 : overhangs[index - 1];
    }

    boolean hasAnimatedSprite(int index) {
        return index > 0 && animated.get(index - 1);
    }

    boolean isExactCube(int index) {
        return index > 0 && data[offset(index - 1, SCENE_TERRAIN_HEADER)] == 0;
    }

    void addCoverageEvidence(BitSet resident, Hasher fingerprint) {
        for (int model = resident.nextSetBit(1); model >= 0; model = resident.nextSetBit(model + 1)) {
            int start = (model - 1) * ROW_SIZE;
            for (int index = start; index < start + ROW_SIZE; index++) fingerprint.putInt(data[index]);
        }
    }

    void pin(int index) { ++leases[index - 1]; }
    void release(int index) { --leases[index - 1]; }

    long uploadBytes() {
        return (long) dirty.cardinality() * ROW_SIZE * Integer.BYTES;
    }

    void upload(int texture) {
        for (int first = dirty.nextSetBit(0); first >= 0;) {
            int end = dirty.nextClearBit(first);
            GL45C.glTextureSubImage2D(texture, 0, 0, first, SCENE_TERRAIN_WIDTH, end - first,
                GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT,
                Arrays.copyOfRange(data, first * ROW_SIZE, end * ROW_SIZE));
            first = dirty.nextSetBit(end);
        }
        dirty.clear();
    }

    void reset() {
        pending.values().forEach(job -> job.cancel(true));
        pending.clear();
        compiler.purge();
        singleModels.clear();
        combinations.clear();
        parts.clear();
        Arrays.fill(leases, 0);
        animated.clear();
        Arrays.fill(overhangs, 0);
        dirty.clear();
        useCounter = 0;
        count = 0;
    }

    @Override
    public void close() {
        reset();
        compiler.shutdownNow();
    }

    private record Captured(int[] row, int quads, int cull, int tintIndex, boolean cubeCandidate, boolean translucent,
            boolean animated, FaceAlbedo.SpritePixels[] sprites, int overhangs) {}
    private record Compiled(int[] row, boolean animated, int overhangs) {}

    private Captured capture() {
        if (parts.isEmpty() || parts.size() > SCENE_TERRAIN_MAX_QUADS) return null;
        int[] row = new int[ROW_SIZE];
        int quads = 0;
        int cull = 0;
        int tintIndex = -1;
        boolean cubeCandidate = parts.size() == 1;
        boolean translucent = false;
        boolean nonTranslucent = false;
        boolean usesAnimatedSprite = false;
        var sprites = new FaceAlbedo.SpritePixels[SCENE_TERRAIN_MAX_QUADS];
        var pixelCopies = new IdentityHashMap<TextureAtlasSprite, FaceAlbedo.SpritePixels>();
        for (var part : parts) {
            if (part.getClass() != SimpleModelWrapper.class) return null;
            for (int face = 0; face <= DIRECTIONS.length; face++) {
                Direction direction = face < DIRECTIONS.length ? DIRECTIONS[face] : null;
                var baked = part.getQuads(direction);
                if (baked.isEmpty()) continue;
                int cullFace = direction == null ? DIRECTIONS.length : direction.get3DDataValue();
                if (direction != null) cull |= 1 << cullFace;
                cubeCandidate &= direction != null && baked.size() == 1;
                for (var quad : baked) {
                    var material = quad.materialInfo();
                    var layer = material.layer();
                    if (quads == SCENE_TERRAIN_MAX_QUADS
                            || (layer != ChunkSectionLayer.CUTOUT && layer != ChunkSectionLayer.SOLID
                                && layer != ChunkSectionLayer.TRANSLUCENT)
                            || !material.sprite().atlasLocation().equals(TextureAtlas.LOCATION_BLOCKS)) return null;
                    translucent |= layer == ChunkSectionLayer.TRANSLUCENT;
                    nonTranslucent |= layer != ChunkSectionLayer.TRANSLUCENT;
                    if (translucent && nonTranslucent) return null;

                    var sprite = material.sprite();
                    usesAnimatedSprite |= sprite.contents().isAnimated();
                    // Copy pixels once per sprite while the atlas is valid on the owner thread.
                    if (!sprite.contents().isAnimated() && !material.isTinted()) {
                        sprites[quads] = pixelCopies.computeIfAbsent(sprite, entry -> new FaceAlbedo.SpritePixels(
                            entry.contents().width(), entry.contents().height(), entry.getU0(), entry.getV0(),
                            entry.getU1(), entry.getV1(), MaterialSpritePixels.copy(entry)));
                    }
                    int flags = cullFace;
                    if (layer == ChunkSectionLayer.CUTOUT) flags |= SCENE_TERRAIN_CUTOUT;
                    if (material.isTinted()) {
                        if (tintIndex >= 0 && tintIndex != material.tintIndex()) return null;
                        tintIndex = material.tintIndex();
                        flags |= SCENE_TERRAIN_TINTED;
                    }
                    cubeCandidate &= quad.direction() == direction && layer != ChunkSectionLayer.CUTOUT;
                    if (!writeQuad(row, quad, sprite, flags, quads++)) return null;
                }
            }
        }
        if (quads == 0) return null;

        int overhangs = 0;
        for (int quad = 0; quad < quads; quad++) {
            int base = offset(0, SCENE_TERRAIN_HEADER + 1 + quad * SCENE_TERRAIN_QUAD_TEXELS);
            for (int vertex = 0; vertex < SCENE_CUBE_CORNERS; vertex++) {
                for (int axis = 0; axis < 3; axis++) {
                    float value = Float.intBitsToFloat(row[base + vertex * 2 * COMPONENTS + axis]);
                    var negative = Direction.fromAxisAndDirection(Direction.Axis.VALUES[axis], Direction.AxisDirection.NEGATIVE);
                    if (value < 0.0f) overhangs |= 1 << negative.get3DDataValue();
                    if (value > 1.0f) overhangs |= 1 << negative.getOpposite().get3DDataValue();
                }
            }
        }
        // Face checks cannot cover the diagonal cells that a two-axis overhang reaches.
        if (Integer.bitCount((overhangs | overhangs >> 1) & 0b010101) > 1) return null;
        return new Captured(row, quads, cull, tintIndex, cubeCandidate, translucent, usesAnimatedSprite, sprites, overhangs);
    }

    private static Compiled compile(Captured captured) {
        int[] row = captured.row();
        int header = offset(0, SCENE_TERRAIN_HEADER);
        int[] baseQuads = new int[DIRECTIONS.length], overlayQuads = new int[DIRECTIONS.length];
        int planarFaces = writePlanarFaces(row, captured.quads(), baseQuads, overlayQuads);
        boolean cube = captured.cubeCandidate() && captured.quads() == DIRECTIONS.length
            && planarFaces == 63 && captured.tintIndex() < 0;
        if (captured.translucent()) {
            if (!cube || captured.animated()) return null;
            for (int face = 0; face < DIRECTIONS.length; face++) {
                var sprite = captured.sprites()[baseQuads[face]];
                if (sprite == null) return null;
                for (int pixel : sprite.argb()) {
                    if ((pixel >>> 24) == 255) return null;
                }
            }
            row[header] = captured.quads();
            row[header + 1] = captured.cull() | SCENE_TERRAIN_TRANSLUCENT_CUBE;
            row[header + 3] = -1;
            return new Compiled(row, false, 0);
        }

        writeFaceAlbedo(row, planarFaces, captured.sprites(), baseQuads, overlayQuads);
        row[header] = cube ? 0 : captured.quads();
        row[header + 1] = captured.cull();
        row[header + 3] = captured.tintIndex();

        if (!cube) {
            writeSecondaryPatches(row, captured.quads(), captured.sprites());
            int lower = offset(0, SCENE_TERRAIN_BOUNDS_MIN);
            int upper = offset(0, SCENE_TERRAIN_BOUNDS_MAX);
            for (int axis = 0; axis < 3; axis++) {
                float min = 1.0f;
                float max = 0.0f;
                for (int quad = 0; quad < captured.quads(); quad++) {
                    int base = offset(0, SCENE_TERRAIN_HEADER + 1 + quad * SCENE_TERRAIN_QUAD_TEXELS);
                    for (int vertex = 0; vertex < SCENE_CUBE_CORNERS; vertex++) {
                        float value = Float.intBitsToFloat(row[base + vertex * 2 * COMPONENTS + axis]);
                        min = Math.min(min, value);
                        max = Math.max(max, value);
                    }
                }
                row[lower + axis] = Float.floatToRawIntBits(Math.max(min, 0.0f));
                row[upper + axis] = Float.floatToRawIntBits(Math.min(max, 1.0f));
            }
        }
        return new Compiled(row, captured.animated(), captured.overhangs());
    }

    boolean rowAvailable() {
        if (count < SCENE_CUBE_CAPACITY) return true;
        for (int row = 0; row < count; ++row) {
            if (leases[row] == 0) return true;
        }
        return false;
    }

    private int freeRow() {
        if (count < SCENE_CUBE_CAPACITY) return count++;
        int oldest = -1;
        for (int row = 0; row < count; ++row) {
            if (leases[row] == 0 && (oldest < 0 || lastUsed[row] < lastUsed[oldest])) oldest = row;
        }
        if (oldest >= 0) {
            // GPU uploads and draws are ordered on the render context, and only retired rows may wrap.
            int index = oldest + 1;
            singleModels.values().removeIf(value -> value == index);
            combinations.values().removeIf(value -> value == index);
        }
        return oldest;
    }

    private static boolean writeQuad(int[] row, BakedQuad quad, TextureAtlasSprite sprite, int flags, int index) {
        int base = offset(0, SCENE_TERRAIN_HEADER + 1 + index * SCENE_TERRAIN_QUAD_TEXELS);
        for (int i = 0; i < SCENE_CUBE_CORNERS; i++) {
            var point = quad.position(i);
            long uv = quad.packedUV(i);
            if (!unit(point.x()) || !unit(point.y()) || !unit(point.z())
                    || !Float.isFinite(Float.intBitsToFloat((int) (uv >>> 32)))
                    || !Float.isFinite(Float.intBitsToFloat((int) uv))) return false;
            int vertex = base + i * 2 * COMPONENTS;
            row[vertex] = Float.floatToRawIntBits(point.x());
            row[vertex + 1] = Float.floatToRawIntBits(point.y());
            row[vertex + 2] = Float.floatToRawIntBits(point.z());
            row[vertex + COMPONENTS] = (int) (uv >>> 32);
            row[vertex + COMPONENTS + 1] = (int) uv;
        }
        int spriteMin = base + SCENE_TERRAIN_QUAD_SPRITE_MIN * COMPONENTS;
        int spriteMax = base + SCENE_TERRAIN_QUAD_SPRITE_MAX * COMPONENTS;
        row[spriteMin + 2] = Float.floatToRawIntBits(sprite.getU0());
        row[spriteMin + 3] = Float.floatToRawIntBits(sprite.getV0());
        row[spriteMax + 2] = Float.floatToRawIntBits(sprite.getU1());
        row[spriteMax + 3] = Float.floatToRawIntBits(sprite.getV1());
        row[base + 3] = flags;
        return true;
    }

    private static int writePlanarFaces(int[] row, int quads, int[] baseQuads, int[] overlayQuads) {
        int solidFaces = 0, overlayFaces = 0, unsupported = 0;
        int[] layers = new int[DIRECTIONS.length];
        for (int index = 0; index < quads; index++) {
            int quad = offset(0, SCENE_TERRAIN_HEADER + 1 + index * SCENE_TERRAIN_QUAD_TEXELS);
            int flags = row[quad + 3];
            int cullFace = flags & 7;
            boolean overlay = (flags & SCENE_TERRAIN_CUTOUT) != 0;
            if (cullFace >= DIRECTIONS.length
                    || !writePlanarFace(row, quad, Direction.from3DDataValue(cullFace), overlay ? 2 : 0)) {
                if (cullFace < DIRECTIONS.length) unsupported |= 1 << cullFace;
                for (var face : DIRECTIONS) {
                    if (isBoundaryPlane(row, quad, face)) unsupported |= 1 << face.get3DDataValue();
                }
                continue;
            }

            int bit = 1 << cullFace;
            if (overlay) {
                if ((overlayFaces & bit) != 0) unsupported |= bit;
                overlayFaces |= bit;
                overlayQuads[cullFace] = index;
                layers[cullFace] |= SCENE_TERRAIN_PLANAR_OVERLAY;
                if ((flags & SCENE_TERRAIN_TINTED) != 0) layers[cullFace] |= SCENE_TERRAIN_PLANAR_OVERLAY_TINTED;
            } else {
                if ((solidFaces & bit) != 0) unsupported |= bit;
                solidFaces |= bit;
                baseQuads[cullFace] = index;
                layers[cullFace] |= flags & SCENE_TERRAIN_TINTED;
            }
        }

        int planar = solidFaces & ~unsupported;
        for (var face : DIRECTIONS) {
            int index = face.get3DDataValue();
            // Affine UV frames use the first three corners, leaving the fourth for flags.
            if ((planar & (1 << index)) != 0) {
                row[offset(0, (index + 1) * SCENE_CUBE_CORNERS - 1) + 2] = SCENE_TERRAIN_PLANAR_VALID | layers[index];
            }
        }
        return planar;
    }

    private static void writeFaceAlbedo(int[] row, int planarFaces, FaceAlbedo.SpritePixels[] sprites,
            int[] baseQuads, int[] overlayQuads) {
        for (var direction : DIRECTIONS) {
            int face = direction.get3DDataValue();
            int layers = row[offset(0, (face + 1) * SCENE_CUBE_CORNERS - 1) + 2];
            boolean overlay = (layers & SCENE_TERRAIN_PLANAR_OVERLAY) != 0;
            // Tinted faces keep shader sampling because tint is applied before linearization per cell.
            if ((planarFaces & (1 << face)) == 0 || (layers & (SCENE_TERRAIN_TINTED | SCENE_TERRAIN_PLANAR_OVERLAY_TINTED)) != 0
                    || sprites[baseQuads[face]] == null || (overlay && sprites[overlayQuads[face]] == null)) continue;
            float[] albedo = FaceAlbedo.average(sprites[baseQuads[face]], faceUv(row, face, 0),
                overlay ? sprites[overlayQuads[face]] : null, overlay ? faceUv(row, face, 2) : null);
            if (albedo == null) continue;
            int texel = offset(0, SCENE_TERRAIN_ALBEDO + face);
            for (int channel = 0; channel < 3; channel++) row[texel + channel] = Float.floatToRawIntBits(albedo[channel]);
            row[texel + 3] = 1;
        }
    }

    private static void writeSecondaryPatches(int[] row, int quads, FaceAlbedo.SpritePixels[] sprites) {
        var surfaces = new ArrayList<SecondarySurfaceCompiler.Quad>(quads);
        for (int index = 0; index < quads; index++) {
            int base = offset(0, SCENE_TERRAIN_HEADER + 1 + index * SCENE_TERRAIN_QUAD_TEXELS);
            float[] positions = new float[3 * SCENE_CUBE_CORNERS], uvs = new float[2 * SCENE_CUBE_CORNERS];
            for (int vertex = 0; vertex < SCENE_CUBE_CORNERS; vertex++) {
                int texel = base + vertex * 2 * COMPONENTS;
                for (int axis = 0; axis < 3; axis++) positions[3 * vertex + axis] = Float.intBitsToFloat(row[texel + axis]);
                uvs[2 * vertex] = Float.intBitsToFloat(row[texel + COMPONENTS]);
                uvs[2 * vertex + 1] = Float.intBitsToFloat(row[texel + COMPONENTS + 1]);
            }
            int flags = row[base + 3];
            surfaces.add(new SecondarySurfaceCompiler.Quad(positions, uvs, (flags & SCENE_TERRAIN_CUTOUT) != 0,
                (flags & SCENE_TERRAIN_TINTED) != 0, sprites[index]));
        }
        var compiled = SecondarySurfaceCompiler.compile(surfaces);
        if (compiled == null) return;
        int texel = offset(0, SCENE_TERRAIN_PATCH);
        for (var patch : new SecondarySurfaceCompiler.Patch[] {compiled.outer(), compiled.inner()}) {
            row[texel] = Float.floatToRawIntBits(patch.plane());
            row[texel + 1] = patch.direction();
            row[texel + 2] = patch.cutout() ? SCENE_TERRAIN_CUTOUT : 0;
            row[texel + 3] = 1;
            for (int channel = 0; channel < 3; channel++) {
                row[texel + COMPONENTS + channel] = Float.floatToRawIntBits(patch.albedo()[channel]);
            }
            row[texel + COMPONENTS + 3] = 1;
            for (int component = 0; component < patch.uv().length; component++) {
                row[texel + 2 * COMPONENTS + component] = Float.floatToRawIntBits(patch.uv()[component]);
            }
            texel += 4 * COMPONENTS;
        }
    }

    private static float[] faceUv(int[] row, int face, int channels) {
        float[] uv = new float[6];
        for (int corner = 0; corner < 3; corner++) {
            int base = offset(0, face * SCENE_CUBE_CORNERS + corner) + channels;
            uv[2 * corner] = Float.intBitsToFloat(row[base]);
            uv[2 * corner + 1] = Float.intBitsToFloat(row[base + 1]);
        }
        return uv;
    }

    private static boolean writePlanarFace(int[] row, int quad, Direction face, int channels) {
        var first = point(row, quad, 0);
        var normal = point(row, quad, 1).sub(first).cross(point(row, quad, 2).sub(first));
        if (normal.dot(face.getStepX(), face.getStepY(), face.getStepZ()) <= 0.0f) return false;

        int plane = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
        int seen = 0, previous = -1;
        int base = offset(0, face.get3DDataValue() * SCENE_CUBE_CORNERS) + channels;
        for (int i = 0; i < SCENE_CUBE_CORNERS; i++) {
            var point = point(row, quad, i);
            int x = corner(point.x()), y = corner(point.y()), z = corner(point.z());
            if ((x | y | z) < 0 || face.getAxis().choose(x, y, z) != plane) return false;
            int a = face.getAxis() == Direction.Axis.X ? y : x;
            int b = face.getAxis() == Direction.Axis.Z ? y : z;
            int corner = a + 2 * b;
            if ((seen & 1 << corner) != 0 || (previous >= 0 && Integer.bitCount(previous ^ corner) != 1)) return false;
            seen |= 1 << corner;
            previous = corner;
            int offset = base + corner * COMPONENTS;
            int uv = quad + i * 2 * COMPONENTS + COMPONENTS;
            row[offset] = row[uv];
            row[offset + 1] = row[uv + 1];
        }
        for (int channel = 0; channel < 2; channel++) {
            float difference = uv(row, base, 0, channel) + uv(row, base, 3, channel)
                - uv(row, base, 1, channel) - uv(row, base, 2, channel);
            if (!Float.isFinite(difference) || Math.abs(difference) > 1e-5f) return false;
        }
        return true;
    }

    private static boolean isBoundaryPlane(int[] row, int quad, Direction face) {
        int axis = face.getAxis().choose(0, 1, 2);
        float plane = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.0f : 0.0f;
        for (int vertex = 0; vertex < SCENE_CUBE_CORNERS; vertex++) {
            if (Float.intBitsToFloat(row[quad + vertex * 2 * COMPONENTS + axis]) != plane) return false;
        }
        return true;
    }

    private static Vector3f point(int[] row, int quad, int vertex) {
        int offset = quad + vertex * 2 * COMPONENTS;
        return new Vector3f(Float.intBitsToFloat(row[offset]), Float.intBitsToFloat(row[offset + 1]),
            Float.intBitsToFloat(row[offset + 2]));
    }

    private static int offset(int row, int texel) {
        return (row * SCENE_TERRAIN_WIDTH + texel) * COMPONENTS;
    }

    private static float uv(int[] row, int base, int corner, int channel) {
        return Float.intBitsToFloat(row[base + corner * COMPONENTS + channel]);
    }

    // Wall torches tilt one model pixel into their support.
    private static boolean unit(float value) {
        return value >= -1.0f / 16.0f && value <= 17.0f / 16.0f;
    }

    private static int corner(float value) {
        return value == 0.0f ? 0 : value == 1.0f ? 1 : -1;
    }
}
