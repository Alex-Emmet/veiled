package net.methanium.veiled.client.atmosphere.scene.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SecondarySurfaceCompilerTest {
    private static final float DEPTH = 3.0f / 16.0f;
    private static final FaceAlbedo.SpritePixels WHITE =
        new FaceAlbedo.SpritePixels(1, 1, 0.0f, 0.0f, 1.0f, 1.0f, new int[] {0xFFFFFFFF});
    private static final FaceAlbedo.SpritePixels WINDOWED =
        new FaceAlbedo.SpritePixels(2, 1, 0.0f, 0.0f, 1.0f, 1.0f, new int[] {0xFFFFFFFF, 0x00FFFFFF});

    @Test
    void westDoorPanelSeedsTheNeighborFromTheBoundaryAndItsCellFromTheInnerFace() {
        var compiled = SecondarySurfaceCompiler.compile(door(WHITE, false));
        assertNotNull(compiled);
        assertEquals(4, compiled.outer().direction());
        assertEquals(0.0f, compiled.outer().plane());
        assertEquals(5, compiled.inner().direction());
        assertEquals(DEPTH, compiled.inner().plane());
        assertArrayEquals(new float[] {1.0f, 1.0f, 1.0f}, compiled.inner().albedo(), 1e-6f);
    }

    @Test
    void cutoutWindowsReflectNothingButKeepTheClosedFace() {
        var compiled = SecondarySurfaceCompiler.compile(door(WINDOWED, true));
        assertNotNull(compiled);
        assertArrayEquals(new float[] {0.5f, 0.5f, 0.5f}, compiled.outer().albedo(), 1e-6f);
        assertArrayEquals(new float[] {0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f}, compiled.outer().uv());
        assertTrue(compiled.outer().cutout());
    }

    @Test
    void layeredQuadsOnOnePlaneAndTintedPanelsAreUnsupported() {
        var layered = new ArrayList<>(door(WHITE, false));
        layered.add(face(0.0f, -1.0f, WHITE, false, false));
        assertNull(SecondarySurfaceCompiler.compile(layered));

        var tinted = new ArrayList<>(door(WHITE, false));
        tinted.set(0, face(0.0f, -1.0f, WHITE, false, true));
        assertNull(SecondarySurfaceCompiler.compile(tinted));
    }

    @Test
    void fullCubesAndWindingAgainstThePlaneAreUnsupported() {
        assertNull(SecondarySurfaceCompiler.compile(List.of(face(0.0f, -1.0f, WHITE, false, false),
            face(1.0f, 1.0f, WHITE, false, false))));
        var reversed = new ArrayList<>(door(WHITE, false));
        reversed.set(0, face(0.0f, 1.0f, WHITE, false, false));
        assertNull(SecondarySurfaceCompiler.compile(reversed));
    }

    private static List<SecondarySurfaceCompiler.Quad> door(FaceAlbedo.SpritePixels sprite, boolean cutout) {
        return List.of(face(0.0f, -1.0f, sprite, cutout, false), face(DEPTH, 1.0f, sprite, cutout, false),
            new SecondarySurfaceCompiler.Quad(new float[] {0, 0, 0, DEPTH, 0, 0, DEPTH, 0, 1, 0, 0, 1},
                new float[8], cutout, false, sprite));
    }

    // A unit quad on the plane x = constant, wound so its normal points along the given sign of x.
    private static SecondarySurfaceCompiler.Quad face(float x, float sign, FaceAlbedo.SpritePixels sprite,
            boolean cutout, boolean tinted) {
        float[] positions = sign > 0
            ? new float[] {x, 0, 0, x, 1, 0, x, 1, 1, x, 0, 1}
            : new float[] {x, 0, 0, x, 0, 1, x, 1, 1, x, 1, 0};
        float[] uvs = new float[8];
        for (int vertex = 0; vertex < 4; vertex++) {
            uvs[2 * vertex] = positions[3 * vertex + 1];
            uvs[2 * vertex + 1] = positions[3 * vertex + 2];
        }
        return new SecondarySurfaceCompiler.Quad(positions, uvs, cutout, tinted, sprite);
    }
}
