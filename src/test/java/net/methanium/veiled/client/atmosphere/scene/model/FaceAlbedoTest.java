package net.methanium.veiled.client.atmosphere.scene.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class FaceAlbedoTest {
    private static final float[] FULL = {0.0f, 0.0f, 1.0f, 0.0f, 0.0f, 1.0f};

    @Test
    void checkerAveragesLinearValuesRatherThanEncodedValues() {
        var checker = sprite(2, 2, 0.0f, 0.0f, 1.0f, 1.0f, 0xFFFFFFFF, 0xFF000000, 0xFF000000, 0xFFFFFFFF);
        assertArrayEquals(new float[] {0.5f, 0.5f, 0.5f}, FaceAlbedo.average(checker, FULL, null, null), 1e-6f);
    }

    @Test
    void coveredOverlayReplacesTheBaseOnlyAboveTheStrictCutoff() {
        var base = sprite(2, 1, 0.0f, 0.0f, 1.0f, 1.0f, 0xFFFF0000, 0xFFFF0000);
        var overlay = sprite(2, 1, 0.0f, 0.0f, 1.0f, 1.0f, 0x800000FF, 0x7F0000FF);
        float[] albedo = FaceAlbedo.average(base, FULL, overlay, FULL);
        assertArrayEquals(new float[] {0.5f, 0.0f, 0.5f}, albedo, 1e-6f);
    }

    @Test
    void partialUvRegionIntegratesOnlyThePatch() {
        var atlas = sprite(2, 1, 0.0f, 0.0f, 1.0f, 1.0f, 0xFFFFFFFF, 0xFF000000);
        float[] left = {0.0f, 0.0f, 0.5f, 0.0f, 0.0f, 1.0f};
        assertArrayEquals(new float[] {1.0f, 1.0f, 1.0f}, FaceAlbedo.average(atlas, left, null, null), 1e-6f);
    }

    @Test
    void uvOutsideTheSpriteIsUnavailable() {
        var sprite = sprite(1, 1, 0.25f, 0.25f, 0.375f, 0.375f, 0xFFFFFFFF);
        assertNull(FaceAlbedo.average(sprite, FULL, null, null));
    }

    private static FaceAlbedo.SpritePixels sprite(int width, int height, float u0, float v0, float u1, float v1,
            int... pixels) {
        return new FaceAlbedo.SpritePixels(width, height, u0, v0, u1, v1, pixels);
    }
}
