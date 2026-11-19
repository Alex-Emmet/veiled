package net.methanium.veiled.hosting.catalogue.panorama;

public final class PanoramaLimits {
    public static final int EDGE = 1024;
    public static final int MAX_MANIFEST_BYTES = 64 * 1024;
    public static final long MAX_FACE_BYTES = 8L * 1024 * 1024;
    public static final long MAX_ASSET_BYTES = 48L * 1024 * 1024;
    public static final int MAX_FRAGMENT_BYTES = 24 * 1024;
    private PanoramaLimits() {}
}
