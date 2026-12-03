package net.methanium.veiled.client.atmosphere.scene;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.joml.Matrix4fc;

final class SceneActorHistory {
    private long[] previous = new long[128];
    private long[] current = new long[128];
    private int previousSize;
    private int size;
    private boolean complete;
    private boolean changed;
    private Map<Integer, Integer> previousActors = new HashMap<>();
    private Map<Integer, Integer> currentActors = new HashMap<>();

    void begin() {
        size = 0;
        currentActors.clear();
    }

    int beginActor() {
        reserve(6);
        int offset = size;
        size += 6;
        return offset;
    }

    void rewind(int mark) {
        size = mark;
    }

    void part(Matrix4fc pose, int light) {
        reserve(13);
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
    }

    boolean finishActor(int offset, int parts, int key, int appearance, double x, double y, double z) {
        current[offset] = parts;
        current[offset + 1] = key;
        current[offset + 2] = appearance;
        current[offset + 3] = Double.doubleToLongBits(x);
        current[offset + 4] = Double.doubleToLongBits(y);
        current[offset + 5] = Double.doubleToLongBits(z);
        currentActors.put(key, offset);
        var old = previousActors.get(key);
        return old != null && previous[old] == parts
            && Arrays.equals(current, offset, size, previous, old, old + size - offset);
    }

    void finish(boolean complete) {
        changed = complete != this.complete || complete
            && !Arrays.equals(current, 0, size, previous, 0, previousSize);
        this.complete = complete;
        var old = previous;
        previous = current;
        current = old;
        previousSize = size;
        var oldActors = previousActors;
        previousActors = currentActors;
        currentActors = oldActors;
    }

    boolean blocked() {
        return !complete;
    }

    boolean changed() {
        return changed;
    }

    private void reserve(int count) {
        if (size + count > current.length) current = Arrays.copyOf(current, 2 * current.length);
    }
}
