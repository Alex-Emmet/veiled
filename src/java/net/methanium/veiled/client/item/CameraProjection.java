package net.methanium.veiled.client.item;

public final class CameraProjection {
    public record Rectangle(int x, int y, int width, int height) {}

    private CameraProjection() {}

    public static float focalFov(float vanillaFov, double focalLengthMm) {
        if (!Float.isFinite(vanillaFov) || vanillaFov <= 0 || vanillaFov >= 180) {
            throw new IllegalArgumentException("Invalid game field of view");
        }
        double baseline = Math.toRadians(CameraCaptureRenderer.horizontalFovDegrees(28)) / 2.0;
        double target = Math.toRadians(CameraCaptureRenderer.horizontalFovDegrees(focalLengthMm)) / 2.0;
        double halfFov = Math.toRadians(vanillaFov) / 2.0;
        return (float) Math.toDegrees(2 * Math.atan(Math.tan(halfFov) * Math.tan(target) / Math.tan(baseline)));
    }

    public static Rectangle centeredCrop(int sourceWidth, int sourceHeight, int outputWidth, int outputHeight) {
        requireDimensions(sourceWidth, sourceHeight);
        requireDimensions(outputWidth, outputHeight);
        double outputAspect = outputWidth / (double) outputHeight;
        int width = Math.min(sourceWidth, (int) Math.floor(sourceHeight * outputAspect));
        int height = Math.min(sourceHeight, (int) Math.floor(sourceWidth / outputAspect));
        return new Rectangle((sourceWidth - width) / 2, (sourceHeight - height) / 2, width, height);
    }

    public static Rectangle centeredFrame(int viewportWidth, int viewportHeight, int outputWidth, int outputHeight) {
        requireDimensions(viewportWidth, viewportHeight);
        requireDimensions(outputWidth, outputHeight);
        double aspect = outputWidth / (double) outputHeight;
        int width = viewportWidth;
        int height = (int) (width / aspect);
        if (height > viewportHeight) {
            height = viewportHeight;
            width = (int) (height * aspect);
        }
        return new Rectangle((viewportWidth - width) / 2, (viewportHeight - height) / 2, width, height);
    }

    private static void requireDimensions(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid image dimensions");
    }
}
