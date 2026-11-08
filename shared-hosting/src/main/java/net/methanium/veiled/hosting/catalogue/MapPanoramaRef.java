package net.methanium.veiled.hosting.catalogue;

public record MapPanoramaRef(String contentDigest, float initialYaw) {
    public MapPanoramaRef {
        PackagePaths.requireHash(contentDigest);
        if (!Float.isFinite(initialYaw)) throw new IllegalArgumentException("Panorama yaw must be finite");
        initialYaw = (float) (((initialYaw + 180.0) % 360.0 + 360.0) % 360.0 - 180.0);
        if (initialYaw == 0) initialYaw = 0;
    }
}
