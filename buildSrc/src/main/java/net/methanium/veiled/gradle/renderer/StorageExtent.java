package net.methanium.veiled.gradle.renderer;

public record StorageExtent(long width, long height, long depth) {
    public StorageExtent {
        if (width <= 0 || height <= 0 || depth <= 0) {
            throw new IllegalArgumentException("Nonpositive storage extent");
        }
    }

    public long texels() {
        return Math.multiplyExact(Math.multiplyExact(width, height), depth);
    }

    public static StorageExtent framebuffer(StorageExtent viewport, String width, String height) {
        return new StorageExtent(axis(viewport.width(), width), axis(viewport.height(), height), 1);
    }

    private static long axis(long viewport, String size) {
        if (!size.contains(".")) return Integer.parseInt(size);
        float scaled = Math.toIntExact(viewport) * Float.parseFloat(size);
        if (!Float.isFinite(scaled) || (double) scaled > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid relative framebuffer size: " + size);
        }
        return (int) scaled;
    }
}
