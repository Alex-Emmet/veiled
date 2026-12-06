package net.methanium.veiled.client.atmosphere.scene;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.client.atmosphere.RendererContract;
import org.joml.Matrix4fc;

final class SceneActorHistory {
    private static final int HEADER_WORDS = 9;
    private static final int PART_WORDS = 15;
    private static final int PART_STRIDE = RendererContract.SCENE_ACTOR_RIGID_ROW_WIDTH * 4;

    private long[] previous = new long[128];
    private long[] current = new long[128];
    private int size;
    private Map<Integer, Integer> previousActors = new HashMap<>();
    private Map<Integer, Integer> currentActors = new HashMap<>();
    private final Set<Integer> geometry = new HashSet<>();
    private boolean translationSupported;

    void begin() {
        size = 0;
        currentActors.clear();
    }

    int beginActor() {
        geometry.clear();
        translationSupported = true;
        reserve(HEADER_WORDS);
        int offset = size;
        size += HEADER_WORDS;
        return offset;
    }

    void rewind(int mark) {
        size = mark;
    }

    void part(Matrix4fc pose, int light, int left, int right) {
        translationSupported &= geometry.add(left);
        reserve(PART_WORDS);
        current[size++] = Float.floatToIntBits(pose.m00());
        current[size++] = Float.floatToIntBits(pose.m01());
        current[size++] = Float.floatToIntBits(pose.m02());
        current[size++] = Float.floatToIntBits(pose.m10());
        current[size++] = Float.floatToIntBits(pose.m11());
        current[size++] = Float.floatToIntBits(pose.m12());
        current[size++] = Float.floatToIntBits(pose.m20());
        current[size++] = Float.floatToIntBits(pose.m21());
        current[size++] = Float.floatToIntBits(pose.m22());
        current[size++] = Float.floatToIntBits(pose.m30());
        current[size++] = Float.floatToIntBits(pose.m31());
        current[size++] = Float.floatToIntBits(pose.m32());
        current[size++] = light;
        current[size++] = left;
        current[size++] = right;
    }

    boolean finishActor(int offset, int firstPart, int endPart, int key, int appearance, double x, double y, double z,
            int geometryGeneration, int[] rows, boolean consecutive) {
        current[offset] = endPart - firstPart;
        current[offset + 1] = key;
        current[offset + 2] = appearance;
        current[offset + 3] = Double.doubleToLongBits(x);
        current[offset + 4] = Double.doubleToLongBits(y);
        current[offset + 5] = Double.doubleToLongBits(z);
        current[offset + 6] = firstPart;
        current[offset + 7] = geometryGeneration;
        current[offset + 8] = translationSupported ? 1 : 0;
        currentActors.put(key, offset);
        var old = previousActors.get(key);
        boolean matches = old != null && previous[old] == current[offset] && previous[old + 2] == appearance
            && previous[old + 7] == geometryGeneration
            && Arrays.equals(current, offset + HEADER_WORDS, size, previous, old + HEADER_WORDS, old + size - offset);
        if (translationSupported) {
            float dx = matches ? (float) (Double.longBitsToDouble(previous[old + 3]) - x) : 0;
            float dy = matches ? (float) (Double.longBitsToDouble(previous[old + 4]) - y) : 0;
            float dz = matches ? (float) (Double.longBitsToDouble(previous[old + 5]) - z) : 0;
            int previousPart = consecutive && matches && previous[old + 8] != 0 && dx * dx + dy * dy + dz * dz <= 64
                ? (int) previous[old + 6] : -1;
            for (int part = firstPart; part < endPart; part++) {
                int row = part * PART_STRIDE;
                rows[row + RendererContract.SCENE_ACTOR_PART_APPEARANCE_TEXEL * 4 + 3] = key;
                int motion = row + RendererContract.SCENE_ACTOR_PART_TRANSLATION_TEXEL * 4;
                int encoded = previousPart < 0 ? 0 : previousPart + part - firstPart + 1;
                SceneActorGeometry.store(rows, motion, dx, dy, dz, encoded);
            }
        }
        return matches && previous[old + 3] == current[offset + 3] && previous[old + 4] == current[offset + 4]
            && previous[old + 5] == current[offset + 5];
    }

    void commit() {
        var old = previous;
        previous = current;
        current = old;
        var oldActors = previousActors;
        previousActors = currentActors;
        currentActors = oldActors;
    }

    private void reserve(int count) {
        if (size + count > current.length) current = Arrays.copyOf(current, 2 * current.length);
    }
}
