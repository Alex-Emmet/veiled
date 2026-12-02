package net.methanium.veiled.client.item;

public final class CameraCaptureRenderer {
    private static final double SENSOR_WIDTH_MM = 36.0;

    private CameraCaptureRenderer() {}

    public static double cropFactor(double focalLengthMm) {
        if (!Double.isFinite(focalLengthMm) || focalLengthMm <= 0) throw new IllegalArgumentException("Invalid focal length");
        return focalLengthMm / 28.0;
    }

    public static double horizontalFovDegrees(double focalLengthMm) {
        if (!Double.isFinite(focalLengthMm) || focalLengthMm <= 0) throw new IllegalArgumentException("Invalid focal length");
        return Math.toDegrees(2.0 * Math.atan(SENSOR_WIDTH_MM / (2.0 * focalLengthMm)));
    }

    public static double verticalFovDegrees(double focalLengthMm, int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid capture dimensions");
        double horizontal = Math.toRadians(horizontalFovDegrees(focalLengthMm));
        double vertical = 2.0 * Math.atan(Math.tan(horizontal / 2.0) * height / width);
        return Math.toDegrees(vertical);
    }
}
