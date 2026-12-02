package net.methanium.veiled.client.atmosphere.reflection;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

final class ReflectionControlPixelsTest {
    @Test
    void filteredControlsSeparateMirrorRoughnessAndBaseCoverage() {
        float[] atlas = new float[4 * 2 * 4];
        int[] controls = {0x00ff5000, 0xff80ff40, 0xff00ffff, 0xffff00ff};
        int[] base = {0xffffffff, 0xffffffff, 0xffffffff, 0x00ffffff};
        ReflectionControlPixels.writeMips(2, 2, controls, base, atlas, 4, 0, false);

        float roughStrength = 128f / 255;
        float roughMoment = roughStrength * (64f / 255) * (64f / 255);
        assertArrayEquals(new float[]{1, 0, 0, 0}, Arrays.copyOfRange(atlas, 0, 4), 1e-6f);
        assertArrayEquals(new float[]{0, roughStrength, roughMoment, 0}, Arrays.copyOfRange(atlas, 4, 8), 1e-6f);
        assertArrayEquals(new float[]{0.25f, roughStrength / 4, roughMoment / 4, 0}, Arrays.copyOfRange(atlas, 8, 12), 1e-6f);
    }

    @Test
    void rectangularSpriteRetainsLastMipAndLeavesAdjacentRowsUnchanged() {
        float[] atlas = new float[4 * 5 * 4];
        int[] controls = {0xffff0000, 0xff0000ff, 0xff0000ff, 0xff0000ff};
        int[] base = {0xffffffff, 0xffffffff, 0xffffffff, 0xffffffff};
        Arrays.fill(atlas, -1);
        ReflectionControlPixels.writeMips(1, 4, controls, base, atlas, 4, 1, false);

        assertEquals(0.25f, atlas[(4 + 2) * 4]);
        assertEquals(-1f, atlas[(4 + 3) * 4]);
        assertEquals(-1f, atlas[(4 * 4 + 1) * 4]);
    }

    @Test
    void materialMipFiltersRoughnessAndNormalByCoverage() {
        float[] atlas = new float[4 * 2 * 4];
        int[] controls = {0xffff8080, 0x8000ff80, 0xff0000ff, 0x00ffffff};
        int[] base = {0xffffffff, 0xffffffff, 0x00ffffff, 0xffffffff};
        ReflectionControlPixels.writeMips(2, 2, controls, base, atlas, 4, 0, true);

        float halfCoverage = 128f / 255;
        assertArrayEquals(new float[]{1, 0, 0, 1}, Arrays.copyOfRange(atlas, 0, 4), 1e-6f);
        assertArrayEquals(new float[]{0, halfCoverage, 0, halfCoverage}, Arrays.copyOfRange(atlas, 4, 8), 1e-6f);
        assertArrayEquals(new float[]{0.25f, halfCoverage / 4, 0, (1 + halfCoverage) / 4},
            Arrays.copyOfRange(atlas, 8, 12), 1e-6f);
    }
}
