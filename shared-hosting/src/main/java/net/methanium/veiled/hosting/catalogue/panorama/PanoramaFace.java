package net.methanium.veiled.hosting.catalogue.panorama;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;

public record PanoramaFace(String id, String path, long bytes, String sha256) {
    public PanoramaFace {
        PackagePaths.requireHash(sha256);
        if (!PanoramaManifest.FACE_ORDER.contains(id) || !path.equals("faces/" + id.toLowerCase(java.util.Locale.ROOT) + ".png")
                || bytes <= 0 || bytes > PanoramaLimits.MAX_FACE_BYTES) throw new IllegalArgumentException("Invalid panorama face");
    }
}
