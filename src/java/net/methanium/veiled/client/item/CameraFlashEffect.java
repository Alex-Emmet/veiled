package net.methanium.veiled.client.item;

/** Adds selective shadow fill to a flash frame without lifting already bright pixels. */
public final class CameraFlashEffect {
    private static final double SHADOW_LIMIT = 0.58;
    private static final double FILL_STRENGTH = 0.68;

    private CameraFlashEffect() {}

    public static void illuminateInPlace(int[] pixels) {
        for (int index = 0; index < pixels.length; index++) pixels[index] = illuminate(pixels[index]);
    }

    public static int illuminate(int rgb) {
        double red = toLinear((rgb >>> 16) & 255);
        double green = toLinear((rgb >>> 8) & 255);
        double blue = toLinear(rgb & 255);
        double luminance = red * 0.2126 + green * 0.7152 + blue * 0.0722;
        if (luminance >= SHADOW_LIMIT) return rgb & 0xFFFFFF;

        double shadow = 1.0 - luminance / SHADOW_LIMIT;
        double fill = (SHADOW_LIMIT - luminance) * FILL_STRENGTH * shadow;
        double illuminated = Math.min(SHADOW_LIMIT, luminance + fill);
        double scale = luminance > 1.0e-6 ? illuminated / luminance : 0;
        if (luminance <= 1.0e-6) red = green = blue = illuminated;
        else { red *= scale; green *= scale; blue *= scale; }
        return (toSrgb(red) << 16) | (toSrgb(green) << 8) | toSrgb(blue);
    }

    private static double toLinear(int channel) {
        double value = channel / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private static int toSrgb(double value) {
        double encoded = value <= 0.0031308 ? value * 12.92 : 1.055 * Math.pow(value, 1.0 / 2.4) - 0.055;
        return (int) Math.round(Math.clamp(encoded, 0, 1) * 255);
    }
}
