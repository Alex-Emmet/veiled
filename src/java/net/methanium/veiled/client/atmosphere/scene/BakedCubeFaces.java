package net.methanium.veiled.client.atmosphere.scene;

import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_CAPACITY;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_CORNERS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_CUTOUT;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_HEADER;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_MAX_QUADS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_QUAD_TEXELS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_WIDTH;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.block.dispatch.WeightedVariants;
import net.minecraft.client.renderer.block.dispatch.multipart.MultiPartModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.SimpleModelWrapper;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import org.joml.Vector3f;

final class BakedCubeFaces {
    private static final int COMPONENTS = 4;
    private static final int CACHE_CAPACITY = 4 * SCENE_CUBE_CAPACITY;
    private static final Direction[] DIRECTIONS = Direction.values();

    private final Map<BlockStateModel, Integer> singleModels = new IdentityHashMap<>();
    private final Map<List<BlockStateModelPart>, Integer> combinations = new HashMap<>();
    private final List<BlockStateModelPart> parts = new ArrayList<>();
    private final RandomSource random = RandomSource.create(0);
    private final int[] data = new int[SCENE_CUBE_CAPACITY * SCENE_TERRAIN_WIDTH * COMPONENTS];
    private int count;
    private boolean changed;

    int index(BlockStateModel model, long seed) {
        Class<?> type = model.getClass();
        boolean single = type == SingleVariant.class;
        if (!single && type != WeightedVariants.class && type != MultiPartModel.class) return 0;
        if (single) {
            var cached = singleModels.get(model);
            if (cached != null) return cached;
        }

        random.setSeed(seed);
        parts.clear();
        model.collectParts(random, parts);
        var cached = combinations.get(parts);
        int index = cached == null ? add() : cached;
        if (cached == null && combinations.size() < CACHE_CAPACITY)
            combinations.put(List.copyOf(parts), index);
        if (single && singleModels.size() < CACHE_CAPACITY)
            singleModels.put(model, index);
        return index;
    }

    int cullFaces(int index) {
        return index == 0 ? 0 : data[offset(index - 1, SCENE_TERRAIN_HEADER) + 1];
    }

    boolean changed() { return changed; }
    int[] data() { return data; }
    void uploaded() { changed = false; }

    void reset() {
        singleModels.clear();
        combinations.clear();
        parts.clear();
        count = 0;
    }

    private int add() {
        if (parts.isEmpty() || parts.size() > SCENE_TERRAIN_MAX_QUADS || count == SCENE_CUBE_CAPACITY) return 0;
        int quads = 0;
        int cull = 0;
        for (var part : parts) {
            if (part.getClass() != SimpleModelWrapper.class) return 0;
            for (var face : DIRECTIONS) {
                var baked = part.getQuads(face);
                if (!baked.isEmpty()) cull |= 1 << face.get3DDataValue();
                for (var quad : baked) {
                    if (!writeQuad(quad, face.get3DDataValue(), quads++)) return 0;
                }
            }
            for (var quad : part.getQuads(null)) {
                if (!writeQuad(quad, DIRECTIONS.length, quads++)) return 0;
            }
        }
        if (quads == 0) return 0;
        int header = offset(count, SCENE_TERRAIN_HEADER);
        data[header] = isExactCube(quads) ? 0 : quads;
        data[header + 1] = cull;
        changed = true;
        return ++count;
    }

    private boolean writeQuad(BakedQuad quad, int cullFace, int index) {
        var material = quad.materialInfo();
        if (index >= SCENE_TERRAIN_MAX_QUADS || material.isTinted() || material.layer().translucent()
                || !material.sprite().atlasLocation().equals(TextureAtlas.LOCATION_BLOCKS)) return false;

        int base = offset(count, SCENE_TERRAIN_HEADER + 1 + index * SCENE_TERRAIN_QUAD_TEXELS);
        for (int i = 0; i < SCENE_CUBE_CORNERS; i++) {
            var point = quad.position(i);
            long uv = quad.packedUV(i);
            if (!unit(point.x()) || !unit(point.y()) || !unit(point.z())
                    || !Float.isFinite(Float.intBitsToFloat((int) (uv >>> 32)))
                    || !Float.isFinite(Float.intBitsToFloat((int) uv))) return false;
            int vertex = base + i * 2 * COMPONENTS;
            data[vertex] = Float.floatToRawIntBits(point.x());
            data[vertex + 1] = Float.floatToRawIntBits(point.y());
            data[vertex + 2] = Float.floatToRawIntBits(point.z());
            data[vertex + COMPONENTS] = (int) (uv >>> 32);
            data[vertex + COMPONENTS + 1] = (int) uv;
        }
        data[base + 3] = cullFace | (material.layer() == ChunkSectionLayer.CUTOUT ? SCENE_TERRAIN_CUTOUT : 0);
        return true;
    }

    private boolean isExactCube(int quads) {
        if (quads != DIRECTIONS.length || parts.size() != 1) return false;
        var part = parts.getFirst();
        if (!part.getQuads(null).isEmpty()) return false;
        for (var face : DIRECTIONS) {
            var faces = part.getQuads(face);
            if (faces.size() != 1) return false;
            var quad = faces.getFirst();
            if (quad.direction() != face || quad.materialInfo().layer() != ChunkSectionLayer.SOLID) return false;

            int plane = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
            var normal = new Vector3f(quad.position(1)).sub(quad.position(0))
                .cross(new Vector3f(quad.position(2)).sub(quad.position(0)));
            if (normal.dot(face.getStepX(), face.getStepY(), face.getStepZ()) <= 0.0f) return false;

            int seen = 0;
            int previous = -1;
            for (int i = 0; i < SCENE_CUBE_CORNERS; i++) {
                var point = quad.position(i);
                int x = corner(point.x()), y = corner(point.y()), z = corner(point.z());
                if ((x | y | z) < 0 || face.getAxis().choose(x, y, z) != plane) return false;
                int a = face.getAxis() == Direction.Axis.X ? y : x;
                int b = face.getAxis() == Direction.Axis.Z ? y : z;
                int corner = a + 2 * b;
                if ((seen & 1 << corner) != 0 || (previous >= 0 && Integer.bitCount(previous ^ corner) != 1))
                    return false;
                seen |= 1 << corner;
                previous = corner;
                int offset = offset(count, face.get3DDataValue() * SCENE_CUBE_CORNERS + corner);
                long uv = quad.packedUV(i);
                data[offset] = (int) (uv >>> 32);
                data[offset + 1] = (int) uv;
            }
            int base = offset(count, face.get3DDataValue() * SCENE_CUBE_CORNERS);
            for (int channel = 0; channel < 2; channel++) {
                float difference = uv(base, 0, channel) + uv(base, 3, channel)
                    - uv(base, 1, channel) - uv(base, 2, channel);
                if (!Float.isFinite(difference) || Math.abs(difference) > 1e-5f) return false;
            }
        }
        return true;
    }

    private static int offset(int row, int texel) {
        return (row * SCENE_TERRAIN_WIDTH + texel) * COMPONENTS;
    }

    private float uv(int base, int corner, int channel) {
        return Float.intBitsToFloat(data[base + corner * COMPONENTS + channel]);
    }

    private static boolean unit(float value) {
        return value >= 0.0f && value <= 1.0f;
    }

    private static int corner(float value) {
        return value == 0.0f ? 0 : value == 1.0f ? 1 : -1;
    }
}
