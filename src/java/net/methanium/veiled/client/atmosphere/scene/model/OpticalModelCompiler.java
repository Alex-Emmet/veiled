package net.methanium.veiled.client.atmosphere.scene.model;

import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_CORNERS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_ALBEDO;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_BOUNDS_MAX;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_BOUNDS_MIN;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_CUTOUT;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_HEADER;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_PATCH;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_PLANAR_OVERLAY;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_PLANAR_OVERLAY_TINTED;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_PLANAR_VALID;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_QUAD_TEXELS;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_TINTED;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_TRANSLUCENT_CUBE;

import static net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas.COMPONENTS;
import static net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas.offset;

import java.util.ArrayList;
import net.methanium.veiled.client.atmosphere.scene.model.BakedModelCapture.Captured;
import net.minecraft.core.Direction;
import org.joml.Vector3f;

final class OpticalModelCompiler {
    private static final Direction[] DIRECTIONS = Direction.values();

    record Compiled(int[] row, int overhangs) {}
    sealed interface CompileResult {
        record Supported(Compiled model) implements CompileResult {}
        record Unsupported(String reason) implements CompileResult {}
        record Failed(RuntimeException cause) implements CompileResult {}
        record Cancelled() implements CompileResult {}
    }

    static CompileResult compile(Captured captured) {
        int[] row = captured.row();
        int header = offset(0, SCENE_TERRAIN_HEADER);
        int[] baseQuads = new int[DIRECTIONS.length], overlayQuads = new int[DIRECTIONS.length];
        int planarFaces = writePlanarFaces(row, captured.quads(), baseQuads, overlayQuads);
        boolean cube = captured.cubeCandidate() && captured.quads() == DIRECTIONS.length
            && planarFaces == 63 && captured.tintIndex() < 0;
        if (captured.translucent()) {
            if (!cube || captured.animated()) return new CompileResult.Unsupported("Translucency requires a static cube");
            for (int face = 0; face < DIRECTIONS.length; face++) {
                var sprite = captured.sprites()[baseQuads[face]];
                if (sprite == null) return new CompileResult.Unsupported("Missing translucent face sprite");
                for (int pixel : sprite.argb()) {
                    if ((pixel >>> 24) == 255) return new CompileResult.Unsupported("Opaque pixels on translucent faces");
                }
            }
            row[header] = captured.quads();
            row[header + 1] = captured.cull() | SCENE_TERRAIN_TRANSLUCENT_CUBE;
            row[header + 3] = -1;
            return new CompileResult.Supported(new Compiled(row, 0));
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
        return new CompileResult.Supported(new Compiled(row, captured.overhangs()));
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

    private static float uv(int[] row, int base, int corner, int channel) {
        return Float.intBitsToFloat(row[base + corner * COMPONENTS + channel]);
    }

    private static int corner(float value) {
        return value == 0.0f ? 0 : value == 1.0f ? 1 : -1;
    }

    private OpticalModelCompiler() {}
}
