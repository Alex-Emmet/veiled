package net.methanium.veiled.client.atmosphere.scene.model;

import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_CORNERS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_CUTOUT;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_HEADER;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_MAX_QUADS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_QUAD_SPRITE_MAX;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_QUAD_SPRITE_MIN;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_QUAD_TEXELS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_TINTED;

import static net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas.COMPONENTS;
import static net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas.ROW_SIZE;
import static net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas.offset;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.client.atmosphere.MaterialSpritePixels;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.SimpleModelWrapper;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;

final class BakedModelCapture {
    private static final Direction[] DIRECTIONS = Direction.values();

    record Captured(int[] row, int quads, int cull, int tintIndex, boolean cubeCandidate, boolean translucent,
            boolean animated, FaceAlbedo.SpritePixels[] sprites, int overhangs) {}
    record ModelCapture(Captured geometry, Map<TextureAtlasSprite, Set<OpticalTextureUse>> animated) {}

    static ModelCapture capture(List<BlockStateModelPart> parts) {
        if (parts.isEmpty() || parts.size() > SCENE_TERRAIN_MAX_QUADS) return null;
        int[] row = new int[ROW_SIZE];
        int quads = 0;
        int cull = 0;
        int tintIndex = -1;
        boolean cubeCandidate = parts.size() == 1;
        boolean translucent = false;
        boolean nonTranslucent = false;
        var dependencies = new IdentityHashMap<TextureAtlasSprite, Set<OpticalTextureUse>>();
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
                    if (sprite.contents().isAnimated()) {
                        if (layer == ChunkSectionLayer.CUTOUT) {
                            dependencies.put(sprite, Set.of(OpticalTextureUse.OPACITY, OpticalTextureUse.SURFACE_COLOUR));
                        } else {
                            dependencies.putIfAbsent(sprite, Set.of(OpticalTextureUse.SURFACE_COLOUR));
                        }
                    }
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
        return new ModelCapture(new Captured(row, quads, cull, tintIndex, cubeCandidate, translucent,
            !dependencies.isEmpty(), sprites, overhangs), Map.copyOf(dependencies));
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

    // Wall torches tilt one model pixel into their support.
    private static boolean unit(float value) {
        return value >= -1.0f / 16.0f && value <= 17.0f / 16.0f;
    }

    private BakedModelCapture() {}
}
