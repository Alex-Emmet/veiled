package net.methanium.veiled.client.atmosphere.scene.model;

import java.util.List;

/**
 * Compiles a boundary-plane model into the two opaque diffuse patches of the closed-face seed model.
 * The outer patch lies on the cell boundary and seeds the neighbor; the inner patch seeds the model's own cell.
 */
final class SecondarySurfaceCompiler {
    record Quad(float[] positions, float[] uvs, boolean cutout, boolean tinted, FaceAlbedo.SpritePixels sprite) {}

    /** Direction uses the Minecraft 3D data value of the patch's outward geometric normal. */
    record Patch(int direction, float plane, float[] albedo, float[] uv, boolean cutout) {}

    record Compiled(Patch outer, Patch inner) {}

    // Negative and positive Direction data values for the x, y and z axes.
    private static final int[][] DIRECTIONS = {{4, 5}, {0, 1}, {2, 3}};

    private SecondarySurfaceCompiler() {}

    static Compiled compile(List<Quad> quads) {
        float[] lower = {1.0f, 1.0f, 1.0f}, upper = {0.0f, 0.0f, 0.0f};
        for (var quad : quads) {
            for (int vertex = 0; vertex < 4; vertex++) {
                for (int axis = 0; axis < 3; axis++) {
                    float value = quad.positions()[3 * vertex + axis];
                    if (!Float.isFinite(value)) return null;
                    lower[axis] = Math.min(lower[axis], value);
                    upper[axis] = Math.max(upper[axis], value);
                }
            }
        }

        int axis = -1;
        for (int candidate = 0; candidate < 3; candidate++) {
            if (upper[candidate] - lower[candidate] < 0.5f && (lower[candidate] == 0.0f) != (upper[candidate] == 1.0f)) {
                if (axis >= 0) return null;
                axis = candidate;
            }
        }
        if (axis < 0) return null;
        for (int other = 0; other < 3; other++) {
            if (other != axis && (lower[other] != 0.0f || upper[other] != 1.0f)) return null;
        }

        boolean positive = upper[axis] == 1.0f;
        float outerPlane = positive ? 1.0f : 0.0f;
        float innerPlane = positive ? lower[axis] : upper[axis];
        int outward = DIRECTIONS[axis][positive ? 1 : 0];
        int inward = DIRECTIONS[axis][positive ? 0 : 1];
        var outer = patch(quads, axis, outerPlane, positive ? 1.0f : -1.0f, outward);
        var inner = patch(quads, axis, innerPlane, positive ? -1.0f : 1.0f, inward);
        return outer == null || inner == null ? null : new Compiled(outer, inner);
    }

    // Exactly one untinted quad must cover the full unit rectangle on the plane, facing the stated side.
    private static Patch patch(List<Quad> quads, int axis, float plane, float sign, int direction) {
        Quad match = null;
        for (var quad : quads) {
            boolean onPlane = true;
            for (int vertex = 0; vertex < 4; vertex++) onPlane &= quad.positions()[3 * vertex + axis] == plane;
            if (!onPlane) continue;
            if (match != null) return null;
            match = quad;
        }
        if (match == null || match.tinted() || match.sprite() == null) return null;

        int u = (axis + 1) % 3, v = (axis + 2) % 3;
        float[] p = match.positions();
        float normal = (p[3 + u] - p[u]) * (p[6 + v] - p[v]) - (p[3 + v] - p[v]) * (p[6 + u] - p[u]);
        if (normal * sign <= 0.0f) return null;

        float[][] corners = new float[4][];
        for (int vertex = 0; vertex < 4; vertex++) {
            float a = p[3 * vertex + u], b = p[3 * vertex + v];
            if ((a != 0.0f && a != 1.0f) || (b != 0.0f && b != 1.0f)) return null;
            int corner = (int) a + 2 * (int) b;
            if (corners[corner] != null) return null;
            corners[corner] = new float[] {match.uvs()[2 * vertex], match.uvs()[2 * vertex + 1]};
        }
        for (int channel = 0; channel < 2; channel++) {
            float difference = corners[0][channel] + corners[3][channel] - corners[1][channel] - corners[2][channel];
            if (!Float.isFinite(difference) || Math.abs(difference) > 1e-5f) return null;
        }

        float[] frame = {corners[0][0], corners[0][1], corners[1][0], corners[1][1], corners[2][0], corners[2][1]};
        float[] albedo = FaceAlbedo.average(match.sprite(), frame, match.cutout(), null, null);
        return albedo == null ? null : new Patch(direction, plane, albedo, frame, match.cutout());
    }
}
