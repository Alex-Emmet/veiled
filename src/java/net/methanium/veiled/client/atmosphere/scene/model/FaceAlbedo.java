package net.methanium.veiled.client.atmosphere.scene.model;

/** Owner-thread copies of sprite pixels and the CPU reference for a planar face's mean linear albedo. */
final class FaceAlbedo {
    // Matches the strict HALF_ALPHA comparison in lib/optics/coverage.glsl.
    private static final float CUTOUT = 0.5f;

    record SpritePixels(int width, int height, float u0, float v0, float u1, float v1, int[] argb) {}

    private FaceAlbedo() {}

    static float[] average(SpritePixels base, float[] baseUv, SpritePixels overlay, float[] overlayUv) {
        return average(base, baseUv, false, overlay, overlayUv);
    }

    /** Averages toLinear(texture) over the face, replacing the base where the overlay passes the cutout. */
    static float[] average(SpritePixels base, float[] baseUv, boolean cutoutBase, SpritePixels overlay, float[] overlayUv) {
        int resolution = Math.max(base.width(), base.height());
        if (overlay != null) resolution = Math.max(resolution, Math.max(overlay.width(), overlay.height()));
        double red = 0.0, green = 0.0, blue = 0.0;
        for (int j = 0; j < resolution; j++) {
            for (int i = 0; i < resolution; i++) {
                float a = (i + 0.5f) / resolution, b = (j + 0.5f) / resolution;
                int index = overlay == null ? -1 : texel(overlay, overlayUv, a, b);
                if (overlay != null && index < 0) return null;
                int pixel = index >= 0 ? overlay.argb()[index] : 0;
                if (index < 0 || (pixel >>> 24) / 255.0f <= CUTOUT) {
                    index = texel(base, baseUv, a, b);
                    if (index < 0) return null;
                    pixel = base.argb()[index];
                    // A cutout hole transmits rather than reflects in the closed-face seed model.
                    if (cutoutBase && (pixel >>> 24) / 255.0f <= CUTOUT) continue;
                }
                red += linear(((pixel >>> 16) & 255) / 255.0);
                green += linear(((pixel >>> 8) & 255) / 255.0);
                blue += linear((pixel & 255) / 255.0);
            }
        }
        double samples = (double) resolution * resolution;
        return new float[] {(float) (red / samples), (float) (green / samples), (float) (blue / samples)};
    }

    static double linear(double encoded) {
        return encoded <= 0.04045 ? encoded / 12.92 : Math.pow((encoded + 0.055) / 1.055, 2.4);
    }

    // The face's affine UV frame uses corners 0, 1 and 2 like veiledSceneUvFrame.
    private static int texel(SpritePixels sprite, float[] uv, float a, float b) {
        float u = uv[0] + a * (uv[2] - uv[0]) + b * (uv[4] - uv[0]);
        float v = uv[1] + a * (uv[3] - uv[1]) + b * (uv[5] - uv[1]);
        float x = (u - sprite.u0()) / (sprite.u1() - sprite.u0());
        float y = (v - sprite.v0()) / (sprite.v1() - sprite.v0());
        if (!(x >= 0.0f && x <= 1.0f && y >= 0.0f && y <= 1.0f)) return -1;
        int column = Math.min(sprite.width() - 1, (int) (x * sprite.width()));
        int row = Math.min(sprite.height() - 1, (int) (y * sprite.height()));
        return row * sprite.width() + column;
    }
}
