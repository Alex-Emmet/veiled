package net.methanium.veiled.hosting.catalogue.panorama;

import java.util.List;

public record PanoramaManifest(String format, String encoding, String convention, int edge, List<PanoramaFace> faces) {
    public static final String FORMAT = "veiled-panorama-v1";
    public static final String ENCODING = "png-u8-v1";
    public static final String CONVENTION = "veiled-cubemap-axes-v1";
    public static final List<String> FACE_ORDER = List.of("PX", "NX", "PY", "NY", "PZ", "NZ");

    public PanoramaManifest {
        faces = List.copyOf(faces);
        if (!FORMAT.equals(format) || !ENCODING.equals(encoding) || !CONVENTION.equals(convention)
                || edge != PanoramaLimits.EDGE || !faces.stream().map(PanoramaFace::id).toList().equals(FACE_ORDER))
            throw new IllegalArgumentException("Unsupported panorama contract");
        long total = 0;
        for (var face : faces) total = Math.addExact(total, face.bytes());
        if (total > PanoramaLimits.MAX_ASSET_BYTES) throw new IllegalArgumentException("Panorama byte limit");
    }
}
