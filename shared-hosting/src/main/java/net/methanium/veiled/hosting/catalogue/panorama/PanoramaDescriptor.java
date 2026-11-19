package net.methanium.veiled.hosting.catalogue.panorama;

import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;

public record PanoramaDescriptor(MapPanoramaRef reference, PackageFile manifest) {
    public PanoramaDescriptor {
        java.util.Objects.requireNonNull(reference);
        java.util.Objects.requireNonNull(manifest);
        if (!manifest.path().equals("payload/media/panoramas/" + reference.contentDigest() + "/manifest.json")
                || !manifest.sha256().equals(reference.contentDigest()) || manifest.bytes() <= 0
                || manifest.bytes() > PanoramaLimits.MAX_MANIFEST_BYTES) throw new IllegalArgumentException("Invalid panorama descriptor");
    }
    public String root() { return "payload/media/panoramas/" + reference.contentDigest() + "/"; }
}
